/*
 * Copyright (C) 2015 The Android Open Source Project
 * Copyright (C) 2024 The LineageOS Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.messaging.datamodel

import com.android.messaging.Factory

import java.util.HashSet

/**
 * Utility abstraction which allows MemoryCaches in an application to register and then when there
 * is memory pressure provide a callback to reclaim the memory in the caches.
 *
 * S7b L3.3: Java -> Kotlin 忠实搬移。
 */
class MemoryCacheManager {
    private val mMemoryCaches = HashSet<MemoryCache>()
    private val mMemoryCacheLock = Any()

    /**
     * Extend this interface to provide a reclaim method on a memory cache.
     */
    interface MemoryCache {
        fun reclaim()
    }

    /**
     * Register the memory cache with the application.
     */
    fun registerMemoryCache(cache: MemoryCache) {
        synchronized(mMemoryCacheLock) { mMemoryCaches.add(cache) }
    }

    /**
     * Unregister the memory cache with the application.
     */
    fun unregisterMemoryCache(cache: MemoryCache) {
        synchronized(mMemoryCacheLock) { mMemoryCaches.remove(cache) }
    }

    /**
     * Reclaim memory in all the memory caches in the application.
     */
    fun reclaimMemory() {
        // We're creating a cache copy in the lock to ensure we're not working on a concurrently
        // modified set, then reclaim outside of the lock to minimize the time within the lock.
        val shallowCopy: HashSet<MemoryCache>
        synchronized(mMemoryCacheLock) {
            shallowCopy = mMemoryCaches.clone() as HashSet<MemoryCache>
        }
        for (cache in shallowCopy) {
            cache.reclaim()
        }
    }

    companion object {
        @JvmStatic
        fun get(): MemoryCacheManager = Factory.get().memoryCacheManager
    }
}
