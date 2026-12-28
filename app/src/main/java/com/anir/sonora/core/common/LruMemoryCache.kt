package com.anir.sonora.core.common

/** Thread-safe LRU cache with bounded capacity to prevent unbounded session memory growth. */
class LruMemoryCache<K : Any, V : Any>(private val capacity: Int) {
    private val backing = object : LinkedHashMap<K, V>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<K, V>?) = size > capacity
    }

    @Synchronized
    operator fun get(key: K): V? = backing[key]

    @Synchronized
    operator fun set(key: K, value: V) {
        backing[key] = value
    }

    @Synchronized
    fun remove(key: K): V? = backing.remove(key)

    @Synchronized
    fun containsKey(key: K): Boolean = backing.containsKey(key)

    @Synchronized
    fun getOrCreate(key: K, factory: () -> V): V = backing[key] ?: factory().also { backing[key] = it }

    @Synchronized
    fun clear() = backing.clear()
}
