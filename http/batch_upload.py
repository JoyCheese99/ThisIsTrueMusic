"""批量上传歌曲到 TrueMusic。

特性：
  - 从 MP3 的 ID3 标签读取 标题 / 艺术家（ffprobe）
  - 从 MP3 内嵌图片提取封面并转成 JPEG（ffmpeg）
  - 歌词按「标题 - 艺术家.lrc」或「文件名.lrc」匹配（忽略标点差异）
  - 只用 Python 标准库，中文路径无编码问题

用法：
    python batch_upload.py --user covers_test --pass 123456 --dry-run
    python batch_upload.py --user covers_test --pass 123456 --limit 3
    python batch_upload.py --user covers_test --pass 123456
"""
from __future__ import annotations

import argparse
import csv
import json
import mimetypes
import os
import re
import subprocess
import sys
import tempfile
import uuid
from pathlib import Path
from urllib import request
from urllib.error import HTTPError, URLError

FFMPEG_DEFAULT = r"E:\ffmpeg-master-latest-win64-gpl-shared\ffmpeg-master-latest-win64-gpl-shared\bin\ffmpeg.exe"
FFPROBE_DEFAULT = r"E:\ffmpeg-master-latest-win64-gpl-shared\ffmpeg-master-latest-win64-gpl-shared\bin\ffprobe.exe"


# --------------------------------------------------------------------- 工具
def norm(text: str | None) -> str:
    """只保留字母/数字/汉字，忽略冒号、括号、横杠、空格等差异。"""
    if not text:
        return ""
    return re.sub(r"[^\w\u4e00-\u9fff]", "", text.lower(), flags=re.UNICODE)


def ffprobe_tags(ffprobe: str, path: Path) -> dict:
    try:
        out = subprocess.run(
            [ffprobe, "-v", "quiet", "-print_format", "json",
             "-show_format", "-show_streams", str(path)],
            capture_output=True, text=True, encoding="utf-8", errors="replace", timeout=60,
        )
        if out.returncode != 0:
            return {}
        return json.loads(out.stdout or "{}")
    except Exception:
        return {}


def extract_cover(ffmpeg: str, mp3: Path, out_jpg: Path) -> Path | None:
    try:
        subprocess.run(
            [ffmpeg, "-y", "-v", "quiet", "-i", str(mp3),
             "-map", "0:v:0", "-c:v", "mjpeg", "-q:v", "2", "-frames:v", "1", str(out_jpg)],
            capture_output=True, timeout=120,
        )
        return out_jpg if out_jpg.exists() and out_jpg.stat().st_size > 0 else None
    except Exception:
        return None


def post_multipart(url: str, token: str, fields: dict, files: dict) -> tuple[int, dict]:
    """files: {name: (filename, bytes, content_type)}"""
    boundary = "----TrueMusic" + uuid.uuid4().hex
    body = bytearray()

    for key, value in fields.items():
        body += f"--{boundary}\r\n".encode()
        body += f'Content-Disposition: form-data; name="{key}"\r\n\r\n'.encode("utf-8")
        body += str(value).encode("utf-8") + b"\r\n"

    for key, (filename, content, ctype) in files.items():
        body += f"--{boundary}\r\n".encode()
        body += (f'Content-Disposition: form-data; name="{key}"; '
                 f'filename="{filename}"\r\n').encode("utf-8")
        body += f"Content-Type: {ctype}\r\n\r\n".encode()
        body += content + b"\r\n"

    body += f"--{boundary}--\r\n".encode()

    req = request.Request(url, data=bytes(body), method="POST")
    req.add_header("Content-Type", f"multipart/form-data; boundary={boundary}")
    req.add_header("Content-Length", str(len(body)))
    if token:
        req.add_header("Authorization", f"Bearer {token}")

    try:
        with request.urlopen(req, timeout=300) as resp:
            raw = resp.read().decode("utf-8", "replace")
            try:
                return resp.status, json.loads(raw)
            except Exception:
                return resp.status, {"raw": raw}
    except HTTPError as e:
        raw = e.read().decode("utf-8", "replace")
        try:
            return e.code, json.loads(raw)
        except Exception:
            return e.code, {"raw": raw}
    except URLError as e:
        return 0, {"error": str(e)}


def login(base: str, user: str, password: str) -> str:
    payload = json.dumps({"username": user, "password": password}).encode("utf-8")
    req = request.Request(base + "/api/auth/login", data=payload, method="POST")
    req.add_header("Content-Type", "application/json")
    with request.urlopen(req, timeout=30) as resp:
        data = json.loads(resp.read().decode("utf-8"))
    token = (data.get("data") or {}).get("token")
    if not token:
        raise SystemExit(f"登录失败: {data}")
    return token


def song_exists(base: str, token: str, title: str, artist: str) -> bool:
    """用列表接口的 keyword 搜索，判断同标题同歌手是否已存在。"""
    from urllib.parse import quote
    url = f"{base}/api/songs?page=1&size=10&keyword={quote(title)}"
    req = request.Request(url)
    if token:
        req.add_header("Authorization", f"Bearer {token}")
    try:
        with request.urlopen(req, timeout=30) as resp:
            data = json.loads(resp.read().decode("utf-8"))
        records = ((data.get("data") or {}).get("records")) or []
        return any(r.get("title") == title and (r.get("artist") or "") == artist for r in records)
    except Exception:
        return False


# --------------------------------------------------------------------- 主流程
def main() -> int:
    ap = argparse.ArgumentParser(description="批量上传歌曲")
    ap.add_argument("--base", default="http://localhost:8081")
    ap.add_argument("--music", default=r"D:\Downloads\jimimusic")
    ap.add_argument("--lyric", default=r"E:\基米音乐\lyric")
    ap.add_argument("--category", type=int, default=1)
    ap.add_argument("--user", required=True)
    ap.add_argument("--pass", dest="password", required=True)
    ap.add_argument("--limit", type=int, default=0, help="只处理前 N 首")
    ap.add_argument("--dry-run", action="store_true", help="只打印，不上传")
    ap.add_argument("--skip-existing", action="store_true", help="同标题同歌手已存在则跳过")
    ap.add_argument("--ffmpeg", default=FFMPEG_DEFAULT)
    ap.add_argument("--ffprobe", default=FFPROBE_DEFAULT)
    args = ap.parse_args()

    music_dir = Path(args.music)
    lyric_dir = Path(args.lyric)
    if not music_dir.exists():
        raise SystemExit(f"音乐目录不存在: {music_dir}")

    # 歌词索引：标题 -> 路径
    lrc_index: dict[str, Path] = {}
    lrc_files = list(lyric_dir.rglob("*.lrc")) if lyric_dir.exists() else []
    for f in lrc_files:
        base = f.stem
        idx = base.rfind(" - ")
        if idx > 0:
            title = base[:idx]
            artist = base[idx + 3:]
            lrc_index.setdefault(norm(title), f)
            lrc_index.setdefault(norm(title + artist), f)
        lrc_index.setdefault(norm(base), f)
    print(f"[lyric] {len(lrc_files)} 个文件，索引 {len(lrc_index)} 条")

    mp3s = sorted(music_dir.rglob("*.mp3"))
    if args.limit > 0:
        mp3s = mp3s[: args.limit]
    print(f"[music] 待处理 {len(mp3s)} 首")

    token = None
    if not args.dry_run:
        token = login(args.base, args.user, args.password)
        print("[auth] 登录成功")

    cover_dir = Path(tempfile.gettempdir()) / "truemusic_covers"
    cover_dir.mkdir(parents=True, exist_ok=True)

    ok = 0
    skipped = 0
    failed: list[dict] = []

    for i, mp3 in enumerate(mp3s, 1):
        prefix = f"[{i}/{len(mp3s)}]"
        info = ffprobe_tags(args.ffprobe, mp3)
        fmt = (info.get("format") or {}).get("tags") or {}
        streams = info.get("streams") or []

        title = fmt.get("title") or mp3.stem
        artist = fmt.get("artist") or "未知艺术家"
        album = fmt.get("album") or ""

        has_cover = any(s.get("codec_type") == "video" for s in streams)
        cover_path = None
        if has_cover:
            cover_path = cover_dir / (re.sub(r'[\\/:*?"<>|]', "_", mp3.stem) + ".jpg")
            if not cover_path.exists():
                cover_path = extract_cover(args.ffmpeg, mp3, cover_path)

        lrc_path = lrc_index.get(norm(title)) or lrc_index.get(norm(mp3.stem))

        flags = f"[{'有' if cover_path else '无'}封面][{'有' if lrc_path else '无'}歌词]"

        if args.dry_run:
            print(f"{prefix} {title} / {artist} {flags}")
            continue

        if args.skip_existing and song_exists(args.base, token, title, artist):
            skipped += 1
            print(f"{prefix} SKIP {title} / {artist} 已存在")
            continue

        fields = {"title": title, "artist": artist, "categoryId": str(args.category)}
        if lrc_path:
            fields["lyric"] = lrc_path.read_text(encoding="utf-8", errors="replace")

        files = {
            "audio": (mp3.name, mp3.read_bytes(), "audio/mpeg"),
        }
        if cover_path:
            files["cover"] = (cover_path.name, cover_path.read_bytes(), "image/jpeg")

        status, data = post_multipart(args.base + "/api/songs", token, fields, files)
        code = data.get("code")
        if code == 200:
            ok += 1
            print(f"{prefix} OK   {title} / {artist} {flags}")
        else:
            print(f"{prefix} FAIL {title} / {artist} -> HTTP {status} {data}")
            failed.append({"file": mp3.name, "title": title, "artist": artist,
                           "http": status, "resp": json.dumps(data, ensure_ascii=False)})

    print(f"\n[result] 成功 {ok} 首，跳过 {skipped} 首，失败 {len(failed)} 首")
    if failed:
        csv_path = Path(__file__).with_name("batch_upload_failed.csv")
        with csv_path.open("w", newline="", encoding="utf-8-sig") as fh:
            writer = csv.DictWriter(fh, fieldnames=["file", "title", "artist", "http", "resp"])
            writer.writeheader()
            writer.writerows(failed)
        print(f"[result] 失败明细: {csv_path}")
    if args.dry_run:
        print("（dry-run，未实际上传）")
    return 0 if not failed else 1


if __name__ == "__main__":
    sys.exit(main())
