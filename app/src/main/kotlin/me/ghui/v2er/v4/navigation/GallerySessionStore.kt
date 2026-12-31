package me.ghui.v2er.v4.navigation

/**
 * 轻量内存索引：图库路由只携带短 `galleryId`，避免整张 URL 列表进入
 * Navigation URI / SavedStateHandle 触发 TransactionTooLargeException。
 * 采用访问序 LRU 并限制最大条数，防止内存无限增长。
 */
object GallerySessionStore {
    private const val MAX_ENTRIES = 16

    private val lock = Any()
    private val sessions = object : LinkedHashMap<String, List<String>>(MAX_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, List<String>>?,
        ): Boolean = size > MAX_ENTRIES
    }
    private var nextId = 0L

    fun put(urls: List<String>): String = synchronized(lock) {
        val galleryId = "g${nextId++}"
        sessions[galleryId] = urls.toList()
        galleryId
    }

    fun get(galleryId: String): List<String> = synchronized(lock) {
        sessions[galleryId] ?: emptyList()
    }
}
