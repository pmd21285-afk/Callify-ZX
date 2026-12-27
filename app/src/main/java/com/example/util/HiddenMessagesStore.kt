package com.example.util

import android.content.Context

/**
 * Per-user, per-chat local storage for "Delete for me" hidden message IDs.
 *
 * Zero-budget & security-preserving design:
 * - Uses 0 Firestore writes (preserves Firebase Spark Plan quota).
 * - Leaves shared Firestore message documents and firestore.rules 100% untouched.
 * - Scoped strictly by [userId] + [chatId] so deleting for me NEVER affects any other user.
 * - Uses synchronous commit() and returns Result<Int> so storage failures surface cleanly.
 */
object HiddenMessagesStore {
    private const val PREFS_NAME = "callify_hidden_messages_v1"

    private fun keyFor(userId: String, chatId: String): String {
        val safeUid = userId.trim().ifBlank { "anon" }
        val safeChat = chatId.trim().ifBlank { "unknown" }
        return "hidden_${safeUid}_$safeChat"
    }

    fun getHiddenIds(context: Context, userId: String, chatId: String): Set<String> {
        if (userId.isBlank() || chatId.isBlank()) return emptySet()
        return runCatching {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.getStringSet(keyFor(userId, chatId), emptySet())?.toSet().orEmpty()
        }.getOrDefault(emptySet())
    }

    fun hideMessages(
        context: Context,
        userId: String,
        chatId: String,
        messageIds: Collection<String>
    ): Result<Int> {
        if (userId.isBlank() || chatId.isBlank()) {
            return Result.failure(IllegalArgumentException("Cannot hide messages without active user/chat."))
        }
        val cleanIds = messageIds.map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        if (cleanIds.isEmpty()) {
            return Result.failure(IllegalArgumentException("No messages selected to delete."))
        }
        return runCatching {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val key = keyFor(userId, chatId)
            val existing = prefs.getStringSet(key, emptySet())?.toMutableSet() ?: mutableSetOf()
            val addedCount = cleanIds.count { existing.add(it) }
            val committed = prefs.edit().putStringSet(key, existing).commit()
            if (!committed) {
                throw IllegalStateException("Could not save hidden messages on this device.")
            }
            addedCount.coerceAtLeast(cleanIds.size)
        }
    }

    fun clearChatHidden(context: Context, userId: String, chatId: String): Result<Unit> {
        if (userId.isBlank() || chatId.isBlank()) return Result.success(Unit)
        return runCatching {
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val committed = prefs.edit().remove(keyFor(userId, chatId)).commit()
            if (!committed) {
                throw IllegalStateException("Could not clear hidden messages on this device.")
            }
        }
    }
}
