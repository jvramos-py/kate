package dev.notnull.rag

import dev.notnull.KateLog
import dev.notnull.llm.OllamaClient
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** Persiste o histórico da conversa no documento único do pgvector. */
object HistoryStore {
    suspend fun append(
        collectionId: String,
        userName: String,
        messageContent: String,
        ollamaClient: OllamaClient,
        vectorClient: VectorClient,
    ) = append(collectionId, listOf(userName to messageContent), ollamaClient, vectorClient)

    /** Grava várias mensagens com uma única leitura, sumarização, embedding e escrita. */
    suspend fun append(
        collectionId: String,
        entries: List<Pair<String, String>>,
        ollamaClient: OllamaClient,
        vectorClient: VectorClient,
    ) {
        if (entries.isEmpty()) return

        val chatData = vectorClient.getChatDocument(collectionId)
        val metadata = chatData?.second

        var summary = metadata?.get("summary")?.jsonPrimitive?.content ?: ""
        val messages =
            metadata
                ?.get("messages")
                ?.jsonArray
                ?.map { it.jsonPrimitive.content }
                ?.toMutableList()
                ?: mutableListOf()

        for ((name, content) in entries) {
            messages.add("$name: $content")
            while (messages.size > MAX_HISTORY_MESSAGES) {
                val oldest = messages.removeAt(0)
                KateLog.debug { "[DEBUG] Sumarizando mensagem antiga: ${oldest.take(30)}..." }
                summary = ollamaClient.updateSummary(summary.ifBlank { null }, oldest)
            }
        }

        val document =
            buildString {
                if (summary.isNotBlank()) {
                    append("Resumo da conversa anterior: $summary\n\n")
                }
                append("Mensagens recentes:\n")
                append(messages.joinToString("\n"))
            }

        val embedding = ollamaClient.getEmbeddings(document) ?: return

        val newMetadata =
            buildJsonObject {
                put("summary", summary)
                put("messages", JsonArray(messages.map { JsonPrimitive(it) }))
            }

        vectorClient.addDocument(
            collectionId = collectionId,
            id = collectionId,
            embedding = embedding,
            document = document,
            metadata = newMetadata,
        )
        KateLog.debug { "[DEBUG] Estado do chat atualizado no documento único." }
    }

    private const val MAX_HISTORY_MESSAGES = 19
}
