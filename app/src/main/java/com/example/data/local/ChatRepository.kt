package com.example.data.local

import kotlinx.coroutines.flow.Flow

class ChatRepository(private val dao: ChatDao) {
    val conversations: Flow<List<ConversationEntity>> = dao.observeConversations()

    fun observeMessages(conversationId: Long): Flow<List<MessageEntity>> =
        dao.observeMessages(conversationId)

    suspend fun getMessagesOnce(conversationId: Long): List<MessageEntity> =
        dao.getMessagesOnce(conversationId)

    suspend fun getOrCreateLatestConversation(): ConversationEntity {
        val latest = dao.getLatestConversation()
        if (latest != null) return latest
        return createConversation()
    }

    suspend fun createConversation(title: String = "नई चैट"): ConversationEntity {
        val now = System.currentTimeMillis()
        val id = dao.insertConversation(
            ConversationEntity(
                title = title,
                createdAt = now,
                updatedAt = now
            )
        )
        return ConversationEntity(id = id, title = title, createdAt = now, updatedAt = now)
    }

    suspend fun addMessage(
        conversationId: Long,
        role: String,
        content: String,
        ocrSourceText: String? = null,
        updateTitleIfFirstUserMsg: Boolean = false
    ): Long {
        val now = System.currentTimeMillis()
        val msgId = dao.insertMessage(
            MessageEntity(
                conversationId = conversationId,
                role = role,
                content = content,
                ocrSourceText = ocrSourceText,
                timestamp = now
            )
        )
        if (updateTitleIfFirstUserMsg && role == "user") {
            val existing = dao.getMessagesOnce(conversationId)
            if (existing.count { it.role == "user" } <= 1) {
                val cleanTitle = content.trim()
                    .replace("\n", " ")
                    .take(36)
                    .ifBlank { "नई चैट" }
                dao.updateConversationTitle(conversationId, cleanTitle, now)
            } else {
                dao.touchConversation(conversationId, now)
            }
        } else {
            dao.touchConversation(conversationId, now)
        }
        return msgId
    }

    suspend fun updateMessageContent(messageId: Long, content: String) {
        dao.updateMessageContent(messageId, content)
    }

    suspend fun deleteMessage(messageId: Long) {
        dao.deleteMessage(messageId)
    }

    suspend fun clearConversation(conversationId: Long) {
        dao.clearConversationMessages(conversationId)
        dao.updateConversationTitle(conversationId, "नई चैट", System.currentTimeMillis())
    }

    suspend fun deleteConversation(conversationId: Long) {
        dao.deleteConversation(conversationId)
    }
}
