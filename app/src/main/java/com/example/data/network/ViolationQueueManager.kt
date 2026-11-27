package com.example.data.network

import com.example.core.config.AppConfigStore
import com.example.data.model.ViolationRequest
import com.squareup.moshi.Types
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Antrean persisten terenkripsi untuk laporan pelanggaran (/api/exam/violation).
 * Jika jaringan terputus saat pelanggaran terjadi, event disimpan aman secara lokal dan
 * otomatis dikirim ulang (retry) begitu koneksi kembali tersedia.
 */
class ViolationQueueManager(
    private val configStore: AppConfigStore
) {
    private val mutex = Mutex()
    private val listType = Types.newParameterizedType(List::class.java, ViolationRequest::class.java)
    private val adapter = NetworkModule.moshi.adapter<List<ViolationRequest>>(listType)

    suspend fun enqueue(request: ViolationRequest) = mutex.withLock {
        val current = readQueueInternal().toMutableList()
        current.add(request)
        saveQueueInternal(current)
    }

    suspend fun pendingCount(): Int = mutex.withLock {
        readQueueInternal().size
    }

    suspend fun drainAndProcess(
        sender: suspend (ViolationRequest) -> Boolean
    ): Int = mutex.withLock {
        val items = readQueueInternal()
        if (items.isEmpty()) return@withLock 0

        val remaining = mutableListOf<ViolationRequest>()
        var sentCount = 0
        for (index in items.indices) {
            val item = items[index]
            val delivered = runCatching { sender(item) }.getOrDefault(false)
            if (delivered) {
                sentCount++
            } else {
                // Pertahankan item yang gagal dan sisa antrean secara berurutan
                remaining.addAll(items.subList(index, items.size))
                break
            }
        }
        saveQueueInternal(remaining)
        sentCount
    }

    suspend fun clear() = mutex.withLock {
        saveQueueInternal(emptyList())
    }

    private fun readQueueInternal(): List<ViolationRequest> {
        val raw = configStore.getViolationQueueJson()
        return runCatching { adapter.fromJson(raw) ?: emptyList() }.getOrDefault(emptyList())
    }

    private fun saveQueueInternal(items: List<ViolationRequest>) {
        val json = runCatching { adapter.toJson(items) }.getOrDefault("[]")
        configStore.saveViolationQueueJson(json)
    }
}
