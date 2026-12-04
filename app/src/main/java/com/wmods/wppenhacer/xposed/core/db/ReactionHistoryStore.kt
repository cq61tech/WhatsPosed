package com.wmods.wppenhacer.xposed.core.db

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.wmods.wppenhacer.xposed.utils.Utils

class ReactionHistoryStore private constructor(context: Context) :
    SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    data class ReactionEvent(
        val id: Long,
        val messageRowId: Long,
        val messageKeyId: String?,
        val senderKey: String,
        val senderName: String?,
        val oldEmoji: String,
        val newEmoji: String,
        val eventType: Int,
        val timestamp: Long
    )

    companion object {
        private const val DB_NAME = "whatsposed_reaction_history.db"
        private const val DB_VERSION = 1
        private const val MAX_EVENTS = 2500
        private const val DEDUP_WINDOW_MS = 3000L

        const val EVENT_CHANGED = 1
        const val EVENT_REMOVED = 2

        @Volatile
        private var instance: ReactionHistoryStore? = null

        fun getInstance(): ReactionHistoryStore =
            instance ?: synchronized(this) {
                instance ?: ReactionHistoryStore(Utils.application).also { instance = it }
            }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS reaction_state (
                message_row_id INTEGER NOT NULL,
                sender_key TEXT NOT NULL,
                last_emoji TEXT NOT NULL,
                updated_at INTEGER NOT NULL,
                PRIMARY KEY (message_row_id, sender_key)
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS reaction_events (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                message_row_id INTEGER NOT NULL,
                message_key_id TEXT,
                sender_key TEXT NOT NULL,
                sender_name TEXT,
                old_emoji TEXT NOT NULL,
                new_emoji TEXT NOT NULL,
                event_type INTEGER NOT NULL,
                timestamp INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_reaction_events_row ON reaction_events(message_row_id)"
        )
        db.execSQL(
            "CREATE INDEX IF NOT EXISTS idx_reaction_events_key ON reaction_events(message_key_id)"
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit

    @Synchronized
    fun getLastEmoji(messageRowId: Long, senderKey: String): String {
        return runCatching {
            readableDatabase.rawQuery(
                "SELECT last_emoji FROM reaction_state WHERE message_row_id = ? AND sender_key = ? LIMIT 1",
                arrayOf(messageRowId.toString(), senderKey)
            ).use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0).orEmpty() else ""
            }
        }.getOrDefault("")
    }

    @Synchronized
    fun updateState(messageRowId: Long, senderKey: String, emoji: String, timestamp: Long) {
        runCatching {
            val cv = ContentValues().apply {
                put("message_row_id", messageRowId)
                put("sender_key", senderKey)
                put("last_emoji", emoji)
                put("updated_at", timestamp)
            }
            writableDatabase.insertWithOnConflict(
                "reaction_state",
                null,
                cv,
                SQLiteDatabase.CONFLICT_REPLACE
            )
        }
    }

    @Synchronized
    fun recordEvent(
        messageRowId: Long,
        messageKeyId: String?,
        senderKey: String,
        senderName: String?,
        oldEmoji: String,
        newEmoji: String,
        eventType: Int,
        timestamp: Long
    ): Boolean {
        return runCatching {
            val db = writableDatabase
            val isDuplicate = db.rawQuery(
                """
                SELECT 1 FROM reaction_events
                WHERE message_row_id = ? AND sender_key = ? AND event_type = ?
                  AND old_emoji = ? AND new_emoji = ? AND ABS(timestamp - ?) < ?
                LIMIT 1
                """.trimIndent(),
                arrayOf(
                    messageRowId.toString(),
                    senderKey,
                    eventType.toString(),
                    oldEmoji,
                    newEmoji,
                    timestamp.toString(),
                    DEDUP_WINDOW_MS.toString()
                )
            ).use { it.moveToFirst() }

            if (isDuplicate) return@runCatching false

            val cv = ContentValues().apply {
                put("message_row_id", messageRowId)
                put("message_key_id", messageKeyId)
                put("sender_key", senderKey)
                put("sender_name", senderName)
                put("old_emoji", oldEmoji)
                put("new_emoji", newEmoji)
                put("event_type", eventType)
                put("timestamp", timestamp)
            }
            db.insert("reaction_events", null, cv)
            pruneOldEvents(db)
            true
        }.getOrDefault(false)
    }

    @Synchronized
    fun hasHistory(messageRowId: Long, messageKeyId: String?): Boolean {
        return runCatching {
            val sql: String
            val args: Array<String>
            if (!messageKeyId.isNullOrBlank()) {
                sql = "SELECT 1 FROM reaction_events WHERE message_row_id = ? OR message_key_id = ? LIMIT 1"
                args = arrayOf(messageRowId.toString(), messageKeyId)
            } else {
                sql = "SELECT 1 FROM reaction_events WHERE message_row_id = ? LIMIT 1"
                args = arrayOf(messageRowId.toString())
            }
            readableDatabase.rawQuery(sql, args).use { it.moveToFirst() }
        }.getOrDefault(false)
    }

    @Synchronized
    fun getHistory(messageRowId: Long, messageKeyId: String?): List<ReactionEvent> {
        return runCatching {
            val sql: String
            val args: Array<String>
            if (!messageKeyId.isNullOrBlank()) {
                sql = """
                    SELECT id, message_row_id, message_key_id, sender_key, sender_name,
                           old_emoji, new_emoji, event_type, timestamp
                    FROM reaction_events
                    WHERE message_row_id = ? OR message_key_id = ?
                    ORDER BY timestamp ASC, id ASC
                """.trimIndent()
                args = arrayOf(messageRowId.toString(), messageKeyId)
            } else {
                sql = """
                    SELECT id, message_row_id, message_key_id, sender_key, sender_name,
                           old_emoji, new_emoji, event_type, timestamp
                    FROM reaction_events
                    WHERE message_row_id = ?
                    ORDER BY timestamp ASC, id ASC
                """.trimIndent()
                args = arrayOf(messageRowId.toString())
            }
            val list = ArrayList<ReactionEvent>()
            readableDatabase.rawQuery(sql, args).use { c ->
                while (c.moveToNext()) {
                    list.add(
                        ReactionEvent(
                            id = c.getLong(0),
                            messageRowId = c.getLong(1),
                            messageKeyId = c.getString(2),
                            senderKey = c.getString(3),
                            senderName = c.getString(4),
                            oldEmoji = c.getString(5),
                            newEmoji = c.getString(6),
                            eventType = c.getInt(7),
                            timestamp = c.getLong(8)
                        )
                    )
                }
            }
            list
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun clearMessageHistory(messageRowId: Long, messageKeyId: String?) {
        runCatching {
            if (!messageKeyId.isNullOrBlank()) {
                writableDatabase.delete(
                    "reaction_events",
                    "message_row_id = ? OR message_key_id = ?",
                    arrayOf(messageRowId.toString(), messageKeyId)
                )
            } else {
                writableDatabase.delete(
                    "reaction_events",
                    "message_row_id = ?",
                    arrayOf(messageRowId.toString())
                )
            }
        }
    }

    private fun pruneOldEvents(db: SQLiteDatabase) {
        runCatching {
            db.execSQL(
                """
                DELETE FROM reaction_events
                WHERE id NOT IN (
                    SELECT id FROM reaction_events ORDER BY id DESC LIMIT $MAX_EVENTS
                )
                """.trimIndent()
            )
        }
    }
}
