package com.truemusic.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.baomidou.mybatisplus.core.conditions.update.UpdateWrapper;
import com.truemusic.common.Result;
import com.truemusic.common.UserContext;
import com.truemusic.entity.Comment;
import com.truemusic.entity.PlaylistSong;
import com.truemusic.entity.Song;
import com.truemusic.entity.SongFavorite;
import com.truemusic.entity.SongLike;
import com.truemusic.mapper.CommentMapper;
import com.truemusic.mapper.PlaylistSongMapper;
import com.truemusic.mapper.SongFavoriteMapper;
import com.truemusic.mapper.SongLikeMapper;
import com.truemusic.mapper.SongMapper;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;

/**
 * 歌曲管理补充接口：删除自己上传的歌、上报播放量。
 *
 * 与既有 SongController 共用 /api/songs 前缀，
 * 方法/路径不冲突，故独立成类，不改动原有代码。
 *
 * 注意：播放量字段 play_count 需要先执行 db/song_play_count.sql 添加。
 */
@RestController
@RequestMapping("/api/songs")
@RequiredArgsConstructor
public class SongManageController {

    private final SongMapper songMapper;
    private final PlaylistSongMapper playlistSongMapper;
    private final SongLikeMapper songLikeMapper;
    private final SongFavoriteMapper songFavoriteMapper;
    private final CommentMapper commentMapper;

    /**
     * 删除自己上传的歌曲（物理删除）。
     * 会一并清理：歌单关联、点赞、收藏、评论。
     *
     * 注意：RustFS 上的音频/封面对象不会被删除（FileService 无删除方法），
     * 如需彻底清理，要另外补 S3 的 deleteObject。
     */
    @DeleteMapping("/{id}")
    public Result<?> deleteSong(@PathVariable Long id) {
        Long userId = UserContext.get();
        if (userId == null) {
            return Result.fail(401, "请先登录");
        }

        Song song = songMapper.selectById(id);
        if (song == null) {
            return Result.fail(404, "歌曲不存在");
        }
        if (song.getUploaderId() == null || !song.getUploaderId().equals(userId)) {
            return Result.fail(403, "只能删除自己上传的歌曲");
        }

        // 清理关联数据
        playlistSongMapper.delete(new LambdaQueryWrapper<PlaylistSong>()
                .eq(PlaylistSong::getSongId, id));
        songLikeMapper.delete(new LambdaQueryWrapper<SongLike>()
                .eq(SongLike::getSongId, id));
        songFavoriteMapper.delete(new LambdaQueryWrapper<SongFavorite>()
                .eq(SongFavorite::getSongId, id));
        commentMapper.delete(new LambdaQueryWrapper<Comment>()
                .eq(Comment::getSongId, id));

        songMapper.deleteById(id);

        return Result.ok("删除成功");
    }

    /**
     * 上报播放记录：给该歌曲播放量 +1。
     *
     * 不需要 body，路径里的 id 即歌曲 ID。
     * 前端在「开始播放」或「播放超过一定比例」时调用一次，
     * 建议同一首歌 30 秒内只报一次，避免刷量。
     *
     * 实现上用 SQL 自增，避免并发下读-改-写丢失更新；
     * 也不依赖 Song 实体新增字段。
     */
    @PostMapping("/{id}/play")
    public Result<?> reportPlay(@PathVariable Long id) {
        // 歌曲存在性校验，避免无效自增
        Song song = songMapper.selectById(id);
        if (song == null) {
            return Result.fail(404, "歌曲不存在");
        }

        songMapper.update(null, new UpdateWrapper<Song>()
                .setSql("play_count = COALESCE(play_count, 0) + 1")
                .eq("id", id));

        return Result.ok("操作成功");
    }
}
