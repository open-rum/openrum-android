package dev.openrum.android.storage

import dev.openrum.core.protocol.EventPriority
import dev.openrum.core.transport.EnvelopeStore
import dev.openrum.core.transport.StoredEnvelope
import java.io.File

/**
 * Crash-safe atomic file queue backed by `context.cacheDir/openrum/`.
 * Uses temp-file + atomic rename so a fatal crash never corrupts persisted JSON,
 * and enforces disk quotas by evicting lower-priority batches first.
 */
class FileEnvelopeStore(
    private val directory: File,
    private val maxFiles: Int = 100,
    private val maxBytes: Long = 10L * 1024L * 1024L,
) : EnvelopeStore {
    init {
        if (!directory.exists()) directory.mkdirs()
    }

    @Synchronized
    override fun write(envelope: StoredEnvelope) {
        if (!directory.exists() && !directory.mkdirs()) return
        val fileName = "${envelope.priority.weight}_${envelope.createdAtMs}_${sanitizeId(envelope.id)}.json"
        val temp = File(directory, "$fileName.tmp")
        val target = File(directory, fileName)
        try {
            temp.writeText(envelope.payloadJson, Charsets.UTF_8)
            if (!temp.renameTo(target)) {
                temp.copyTo(target, overwrite = true)
                temp.delete()
            }
            enforceQuota()
        } catch (_: Exception) {
            temp.delete()
        }
    }

    @Synchronized
    override fun peek(limit: Int): List<StoredEnvelope> {
        val files = listQueueFiles()
        return files.sortedWith(
            compareByDescending<File> { parsePriority(it.name).weight }
                .thenBy { parseCreatedAt(it.name) },
        ).take(limit).mapNotNull { file ->
            try {
                StoredEnvelope(
                    id = file.name,
                    payloadJson = file.readText(Charsets.UTF_8),
                    priority = parsePriority(file.name),
                    createdAtMs = parseCreatedAt(file.name),
                )
            } catch (_: Exception) {
                file.delete()
                null
            }
        }
    }

    @Synchronized
    override fun delete(id: String) {
        File(directory, id).delete()
    }

    @Synchronized
    override fun size(): Int = listQueueFiles().size

    private fun enforceQuota() {
        val files = listQueueFiles().toMutableList()
        var totalBytes = files.sumOf { it.length() }
        if (files.size <= maxFiles && totalBytes <= maxBytes) return

        // Evict lowest-priority, oldest files first; preserve crash/error envelopes.
        files.sortWith(
            compareBy<File> { parsePriority(it.name).weight }
                .thenBy { parseCreatedAt(it.name) },
        )
        val iterator = files.iterator()
        while (iterator.hasNext() && (files.size > maxFiles || totalBytes > maxBytes)) {
            val victim = iterator.next()
            totalBytes -= victim.length()
            victim.delete()
            iterator.remove()
        }
    }

    private fun listQueueFiles(): List<File> =
        directory.listFiles { file -> file.isFile && file.name.endsWith(".json") }?.toList().orEmpty()

    private fun parsePriority(name: String): EventPriority {
        val weight = name.substringBefore('_').toIntOrNull() ?: EventPriority.NORMAL.weight
        return EventPriority.values().firstOrNull { it.weight == weight } ?: EventPriority.NORMAL
    }

    private fun parseCreatedAt(name: String): Long {
        val parts = name.split('_')
        return parts.getOrNull(1)?.toLongOrNull() ?: 0L
    }

    private fun sanitizeId(raw: String): String =
        raw.replace(Regex("[^A-Za-z0-9._-]"), "_").take(80)
}
