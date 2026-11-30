package com.truemusic.controller;

import com.baomidou.mybatisplus.core.conditions.query.LambdaQueryWrapper;
import com.truemusic.common.Result;
import com.truemusic.common.UserContext;
import com.truemusic.entity.Playlist;
import com.truemusic.entity.PlaylistSong;
import com.truemusic.mapper.PlaylistMapper;
import com.truemusic.mapper.PlaylistSongMapper;
import com.truemusic.service.FileService;
import lombok.RequiredArgsConstructor;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.multipart.MultipartFile;

/**
 * 歌单管理补充接口（修改 / 删除 / 移除歌曲）。
 *
 * 与既有 PlaylistController 共用 /api/playlists 前缀，
 * 但方法与路径都不冲突，故单独一个类，避免改动原有代码。
 */
@RestController
@RequestMapping("/api/playlists")
@RequiredArgsConstructor
public class PlaylistManageController {

    private static final String COVER_DIR = "hajimi/playlist_cover";

    private final PlaylistMapper playlistMapper;
    private final PlaylistSongMapper playlistSongMapper;
    private final FileService fileService;

    /**
     * 修改歌单：名称、简介、封面，三者都可选（只传要改的）。
     * 前端必须用 form-data。
     */
    @PutMapping("/{id}")
    public Result<?> updatePlaylist(
            @PathVariable Long id,
            @RequestParam(value = "name", required = false) String name,
            @RequestParam(value = "description", required = false) String description,
            @RequestParam(value = "cover", required = false) MultipartFile cover) {

        Long userId = UserContext.get();
        if (userId == null) {
            return Result.fail(401, "请先登录");
        }

        Playlist playlist = playlistMapper.selectById(id);
        if (playlist == null) {
            return Result.fail(404, "歌单不存在");
        }
        if (!userId.equals(playlist.getUserId())) {
            return Result.fail(403, "只能修改自己创建的歌单");
        }

        boolean changed = false;

        if (name != null && !name.trim().isEmpty()) {
            playlist.setName(name.trim());
            changed = true;
        }
        if (description != null) {
            // 允许传空串来清空简介
            playlist.setDescription(description.trim());
            changed = true;
        }
        if (cover != null && !cover.isEmpty()) {
            String coverKey = fileService.uploadFile(cover, COVER_DIR);
            playlist.setCoverKey(coverKey);
            changed = true;
        }

        if (!changed) {
            return Result.fail(400, "没有需要修改的内容");
        }

        playlistMapper.updateById(playlist);
        return Result.ok("修改成功");
    }

    /** 删除歌单，同时清掉歌单与歌曲的关联记录。 */
    @DeleteMapping("/{id}")
    public Result<?> deletePlaylist(@PathVariable Long id) {
        Long userId = UserContext.get();
        if (userId == null) {
            return Result.fail(401, "请先登录");
        }

        Playlist playlist = playlistMapper.selectById(id);
        if (playlist == null) {
            return Result.fail(404, "歌单不存在");
        }
        if (!userId.equals(playlist.getUserId())) {
            return Result.fail(403, "只能删除自己创建的歌单");
        }

        // 先删关联，再删歌单，避免留下孤儿记录
        playlistSongMapper.delete(new LambdaQueryWrapper<PlaylistSong>()
                .eq(PlaylistSong::getPlaylistId, id));
        playlistMapper.deleteById(id);

        return Result.ok("删除成功");
    }

    /** 把某首歌移出歌单（只解除关联，不删除歌曲本身）。 */
    @DeleteMapping("/{playlistId}/songs/{songId}")
    public Result<?> removeSongFromPlaylist(@PathVariable Long playlistId,
                                            @PathVariable Long songId) {
        Long userId = UserContext.get();
        if (userId == null) {
            return Result.fail(401, "请先登录");
        }

        Playlist playlist = playlistMapper.selectById(playlistId);
        if (playlist == null) {
            return Result.fail(404, "歌单不存在");
        }
        if (!userId.equals(playlist.getUserId())) {
            return Result.fail(403, "只能操作自己的歌单");
        }

        int removed = playlistSongMapper.delete(new LambdaQueryWrapper<PlaylistSong>()
                .eq(PlaylistSong::getPlaylistId, playlistId)
                .eq(PlaylistSong::getSongId, songId));

        return removed > 0 ? Result.ok("移除成功") : Result.fail(404, "该歌曲不在这个歌单中");
    }
}
