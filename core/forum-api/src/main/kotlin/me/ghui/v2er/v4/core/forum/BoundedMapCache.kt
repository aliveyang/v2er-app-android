package me.ghui.v2er.v4.core.forum

/**
 * 线程安全的有界 LRU 映射缓存（默认最多 128 项，超出时按最近最少使用顺序淘汰），
 * 供各站点实现复用（如话题楼层/动作状态缓存）。
 */
class BoundedMapCache<V>(private val maxEntries: Int = 128) {
    init {
        require(maxEntries > 0) { "maxEntries must be > 0, was $maxEntries" }
    }

    private val lock = Any()
    private val entries = LinkedHashMap<String, V>(16, 0.75f, true)

    operator fun get(key: String): V? = synchronized(lock) { entries[key] }

    operator fun set(key: String, value: V) {
        synchronized(lock) {
            entries[key] = value
            trim()
        }
    }

    fun remove(key: String): V? = synchronized(lock) { entries.remove(key) }

    fun clear() {
        synchronized(lock) { entries.clear() }
    }

    fun computeIfAbsent(key: String, factory: () -> V): V = synchronized(lock) {
        entries[key] ?: factory().also { created ->
            entries[key] = created
            trim()
        }
    }

    fun computeIfPresent(key: String, remapping: (String, V) -> V): V? = synchronized(lock) {
        val existing = entries[key] ?: return@synchronized null
        val updated = remapping(key, existing)
        entries[key] = updated
        updated
    }

    private fun trim() {
        while (entries.size > maxEntries) {
            val iterator = entries.entries.iterator()
            if (!iterator.hasNext()) break
            iterator.next()
            iterator.remove()
        }
    }
}
