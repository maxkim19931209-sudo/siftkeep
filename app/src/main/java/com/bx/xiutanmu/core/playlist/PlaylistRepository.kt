package com.bx.xiutanmu.core.playlist

import com.bx.xiutanmu.core.database.DownloadDao
import com.bx.xiutanmu.core.database.DownloadEntity
import com.bx.xiutanmu.core.database.PlaylistDao
import com.bx.xiutanmu.core.database.PlaylistEntity
import com.bx.xiutanmu.core.database.PlaylistItemEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

/**
 * 独立播单仓库：支持新建播单、重命名、删除、音视频混排增删、手动上下排序与一键读取播放队列。
 */
class PlaylistRepository(
    private val playlistDao: PlaylistDao,
    private val downloadDao: DownloadDao,
) {
    val playlists: Flow<List<PlaylistEntity>> = playlistDao.observePlaylists()
    val allItems: Flow<List<PlaylistItemEntity>> = playlistDao.observeAllItems()

    fun observeItems(playlistId: Long): Flow<List<PlaylistItemEntity>> = playlistDao.observeItems(playlistId)

    suspend fun createPlaylist(name: String): Long = withContext(Dispatchers.IO) {
        val clean = name.trim().ifEmpty { "新建播单" }.take(32)
        playlistDao.insertPlaylist(PlaylistEntity(name = clean))
    }

    suspend fun renamePlaylist(id: Long, newName: String) = withContext(Dispatchers.IO) {
        val clean = newName.trim().take(32)
        if (clean.isNotEmpty()) playlistDao.renamePlaylist(id, clean)
    }

    suspend fun deletePlaylist(id: Long) = withContext(Dispatchers.IO) {
        playlistDao.deleteItemsByPlaylist(id)
        playlistDao.deletePlaylist(id)
    }

    /** 将库内条目加入指定播单（自动防重复） */
    suspend fun addItemToPlaylist(playlistId: Long, downloadId: Long): Boolean = withContext(Dispatchers.IO) {
        val existing = playlistDao.getItems(playlistId)
        if (existing.any { it.downloadId == downloadId }) return@withContext false
        val nextPos = playlistDao.maxPosition(playlistId) + 1
        playlistDao.insertItem(
            PlaylistItemEntity(
                playlistId = playlistId,
                downloadId = downloadId,
                position = nextPos,
            ),
        )
        playlistDao.touchPlaylist(playlistId)
        true
    }

    suspend fun removeItem(itemId: Long, playlistId: Long) = withContext(Dispatchers.IO) {
        playlistDao.deleteItem(itemId)
        playlistDao.touchPlaylist(playlistId)
    }

    /** 播单内条目上下移动排序 */
    suspend fun moveItem(playlistId: Long, fromIndex: Int, toIndex: Int) = withContext(Dispatchers.IO) {
        val list = playlistDao.getItems(playlistId).toMutableList()
        if (fromIndex !in list.indices || toIndex !in list.indices || fromIndex == toIndex) return@withContext
        val moved = list.removeAt(fromIndex)
        list.add(toIndex, moved)
        val reindexed = list.mapIndexed { idx, item -> item.copy(position = idx) }
        playlistDao.updateItems(reindexed)
        playlistDao.touchPlaylist(playlistId)
    }

    /** 解析播单内实际可播放的库内音视频实体列表（保持播单顺序） */
    suspend fun resolvePlayableItems(playlistId: Long): List<DownloadEntity> = withContext(Dispatchers.IO) {
        val entries = playlistDao.getItems(playlistId)
        entries.mapNotNull { entry -> downloadDao.getById(entry.downloadId) }
    }
}
