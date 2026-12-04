package com.wmods.wppenhacer.xposed.features.general

import android.app.Activity
import android.app.AlertDialog
import android.content.ContentValues
import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import android.os.Handler
import android.os.Looper
import android.text.format.DateFormat
import android.widget.Toast
import com.highcapable.kavaref.KavaRef.Companion.resolve
import com.highcapable.yukihookapi.extension.kavaref.hook
import com.wmods.wppenhacer.R
import com.wmods.wppenhacer.xposed.core.Feature
import com.wmods.wppenhacer.xposed.core.WppCore
import com.wmods.wppenhacer.xposed.core.components.FMessageWpp
import com.wmods.wppenhacer.xposed.core.db.MessageStore
import com.wmods.wppenhacer.xposed.core.db.ReactionHistoryStore
import com.wmods.wppenhacer.xposed.features.providers.ContextMenuActionProvider
import com.wmods.wppenhacer.xposed.utils.Utils

class ReactionHistory(classLoader: ClassLoader, preferences: SharedPreferences) :
    Feature(classLoader, preferences) {

    companion object {
        const val PREF_ENABLED = "reaction_history"
        const val PREF_CAPTURE_REMOVED = "reaction_history_removed"
        const val PREF_CAPTURE_CHANGED = "reaction_history_changed"
        const val PREF_INCLUDE_ME = "reaction_history_include_me"
        const val PREF_SHOW_TOAST = "reaction_history_toast"

        private const val TABLE_ADD_ON = "message_add_on"
        private const val TABLE_REACTION = "message_add_on_reaction"
        private const val SENDER_ME = "me"
        private const val MAX_DELETE_BATCH = 3
    }

    private data class AddOnMeta(
        val addOnRowId: Long,
        val parentRowId: Long,
        val senderJidRowId: Long,
        val chatRowId: Long,
        val fromMe: Int,
        val timestamp: Long
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val inHook = ThreadLocal.withInitial { false }

    override fun doHook() {
        if (!xprefs.getBoolean(PREF_ENABLED, false)) return

        hookSqliteMutations()
        registerContextMenu()
    }

    private fun hookSqliteMutations() {
        SQLiteDatabase::class.java.resolve().firstMethod {
            name = "insertWithOnConflict"
            parameters(
                String::class.java,
                String::class.java,
                ContentValues::class.java,
                Int::class.javaPrimitiveType!!
            )
        }.hook {
            before {
                val db = instance as? SQLiteDatabase ?: return@before
                val table = args.getOrNull(0) as? String ?: return@before
                if (table != TABLE_REACTION || !isMsgStoreDatabase(db.path)) return@before
                val values = args.getOrNull(2) as? ContentValues ?: return@before
                runGuarded { handleReactionUpsert(db, values) }
            }
        }

        SQLiteDatabase::class.java.resolve().firstMethod {
            name = "updateWithOnConflict"
            parameters(
                String::class.java,
                ContentValues::class.java,
                String::class.java,
                Array<String>::class.java,
                Int::class.javaPrimitiveType!!
            )
        }.hook {
            before {
                val db = instance as? SQLiteDatabase ?: return@before
                val table = args.getOrNull(0) as? String ?: return@before
                if (table != TABLE_REACTION || !isMsgStoreDatabase(db.path)) return@before
                val values = args.getOrNull(1) as? ContentValues ?: return@before
                if (!values.containsKey("reaction")) return@before
                val where = args.getOrNull(2) as? String
                @Suppress("UNCHECKED_CAST")
                val whereArgs = args.getOrNull(3) as? Array<String>
                runGuarded { handleReactionUpdate(db, values, where, whereArgs) }
            }
        }

        SQLiteDatabase::class.java.resolve().firstMethod {
            name = "delete"
            parameters(String::class.java, String::class.java, Array<String>::class.java)
        }.hook {
            before {
                val db = instance as? SQLiteDatabase ?: return@before
                val table = args.getOrNull(0) as? String ?: return@before
                if ((table != TABLE_REACTION && table != TABLE_ADD_ON) || !isMsgStoreDatabase(db.path)) {
                    return@before
                }
                val where = args.getOrNull(1) as? String
                if (where.isNullOrBlank()) return@before
                @Suppress("UNCHECKED_CAST")
                val whereArgs = args.getOrNull(2) as? Array<String>
                runGuarded {
                    if (table == TABLE_REACTION) {
                        handleReactionDelete(db, where, whereArgs)
                    } else {
                        handleAddOnDelete(db, where, whereArgs)
                    }
                }
            }
        }
    }

    private fun registerContextMenu() {
        ContextMenuActionProvider.register { activity, _, wpp ->
            val rowId = runCatching { wpp.rowId }.getOrDefault(-1L)
            val keyId = if (rowId > 0L) {
                runCatching { MessageStore.getInstance().getOriginalMessageKey(rowId) }
                    .getOrNull()?.takeIf { it.isNotBlank() }
            } else null

            if (rowId <= 0L && keyId == null) return@register null
            if (!ReactionHistoryStore.getInstance().hasHistory(rowId, keyId)) return@register null

            ContextMenuActionProvider.ContextMenuAction(
                title = Utils.getString(R.string.reaction_history_action)
            ) {
                showHistoryDialog(activity, rowId, keyId)
            }
        }
    }

    private fun handleReactionUpsert(db: SQLiteDatabase, values: ContentValues) {
        val addOnRowId = values.getAsLong("message_add_on_row_id") ?: return
        val newEmoji = values.getAsString("reaction").orEmpty().trim()
        val ts = values.getAsLong("sender_timestamp")?.takeIf { it > 0L } ?: System.currentTimeMillis()
        val meta = queryAddOnMeta(db, addOnRowId) ?: return

        val existingInDb = queryExistingReaction(db, addOnRowId).ifEmpty {
            queryPreviousActiveReactionForSender(db, meta, excludeAddOnRowId = addOnRowId)
        }
        processTransition(db, meta, existingInDb, newEmoji, ts)
    }

    private fun handleReactionUpdate(
        db: SQLiteDatabase,
        values: ContentValues,
        where: String?,
        whereArgs: Array<String>?
    ) {
        if (where.isNullOrBlank()) return
        val newEmoji = values.getAsString("reaction").orEmpty().trim()
        val ts = values.getAsLong("sender_timestamp")?.takeIf { it > 0L } ?: System.currentTimeMillis()
        val rows = ArrayList<Pair<Long, String>>()
        runCatching {
            db.rawQuery(
                "SELECT message_add_on_row_id, reaction FROM $TABLE_REACTION WHERE $where LIMIT ${MAX_DELETE_BATCH + 1}",
                whereArgs
            ).use { c ->
                while (c.moveToNext()) {
                    rows.add(c.getLong(0) to c.getString(1).orEmpty().trim())
                }
            }
        }
        if (rows.isEmpty() || rows.size > MAX_DELETE_BATCH) return
        for ((addOnRowId, oldDbEmoji) in rows) {
            val meta = queryAddOnMeta(db, addOnRowId) ?: continue
            processTransition(db, meta, oldDbEmoji, newEmoji, ts)
        }
    }

    private fun handleReactionDelete(db: SQLiteDatabase, where: String, whereArgs: Array<String>?) {
        val rows = ArrayList<Pair<Long, String>>()
        runCatching {
            db.rawQuery(
                "SELECT message_add_on_row_id, reaction FROM $TABLE_REACTION WHERE $where LIMIT ${MAX_DELETE_BATCH + 1}",
                whereArgs
            ).use { c ->
                while (c.moveToNext()) {
                    rows.add(c.getLong(0) to c.getString(1).orEmpty().trim())
                }
            }
        }
        if (rows.isEmpty() || rows.size > MAX_DELETE_BATCH) return
        val now = System.currentTimeMillis()
        for ((addOnRowId, oldDbEmoji) in rows) {
            if (oldDbEmoji.isEmpty()) continue
            val meta = queryAddOnMeta(db, addOnRowId) ?: continue
            processTransition(db, meta, oldDbEmoji, "", now)
        }
    }

    private fun handleAddOnDelete(db: SQLiteDatabase, where: String, whereArgs: Array<String>?) {
        val captured = ArrayList<Pair<AddOnMeta, String>>()
        runCatching {
            db.rawQuery(
                """
                SELECT a._id, a.parent_message_row_id, a.sender_jid_row_id, a.chat_row_id,
                       a.from_me, a.timestamp, r.reaction
                FROM $TABLE_ADD_ON a
                INNER JOIN $TABLE_REACTION r ON r.message_add_on_row_id = a._id
                WHERE a._id IN (SELECT _id FROM $TABLE_ADD_ON WHERE $where)
                LIMIT ${MAX_DELETE_BATCH + 1}
                """.trimIndent(),
                whereArgs
            ).use { c ->
                while (c.moveToNext()) {
                    val emoji = c.getString(6).orEmpty().trim()
                    if (emoji.isEmpty()) continue
                    val meta = AddOnMeta(
                        addOnRowId = c.getLong(0),
                        parentRowId = c.getLong(1),
                        senderJidRowId = c.getLong(2),
                        chatRowId = c.getLong(3),
                        fromMe = c.getInt(4),
                        timestamp = c.getLong(5)
                    )
                    captured.add(meta to emoji)
                }
            }
        }
        if (captured.isEmpty() || captured.size > MAX_DELETE_BATCH) return
        val now = System.currentTimeMillis()
        for ((meta, oldDbEmoji) in captured) {
            processTransition(db, meta, oldDbEmoji, "", now)
        }
    }

    private fun processTransition(
        db: SQLiteDatabase,
        meta: AddOnMeta,
        oldDbEmoji: String,
        newEmoji: String,
        timestamp: Long
    ) {
        if (meta.parentRowId <= 0L) return
        if (meta.fromMe == 1 && !xprefs.getBoolean(PREF_INCLUDE_ME, true)) return

        val (senderKey, senderName) = resolveSender(db, meta)
        val store = ReactionHistoryStore.getInstance()
        val oldEmoji = oldDbEmoji.ifEmpty { store.getLastEmoji(meta.parentRowId, senderKey) }

        if (oldEmoji == newEmoji) {
            if (newEmoji.isNotEmpty()) {
                store.updateState(meta.parentRowId, senderKey, newEmoji, timestamp)
            }
            return
        }

        val eventType = when {
            oldEmoji.isNotEmpty() && newEmoji.isEmpty() -> ReactionHistoryStore.EVENT_REMOVED
            oldEmoji.isNotEmpty() && newEmoji.isNotEmpty() -> ReactionHistoryStore.EVENT_CHANGED
            else -> 0
        }

        store.updateState(meta.parentRowId, senderKey, newEmoji, timestamp)

        if (eventType == 0) return
        if (eventType == ReactionHistoryStore.EVENT_REMOVED &&
            !xprefs.getBoolean(PREF_CAPTURE_REMOVED, true)
        ) return
        if (eventType == ReactionHistoryStore.EVENT_CHANGED &&
            !xprefs.getBoolean(PREF_CAPTURE_CHANGED, true)
        ) return

        val messageKeyId = queryMessageKeyId(db, meta.parentRowId)
        val recorded = store.recordEvent(
            messageRowId = meta.parentRowId,
            messageKeyId = messageKeyId,
            senderKey = senderKey,
            senderName = senderName,
            oldEmoji = oldEmoji,
            newEmoji = newEmoji,
            eventType = eventType,
            timestamp = timestamp
        )

        if (recorded && xprefs.getBoolean(PREF_SHOW_TOAST, true)) {
            val who = formatDisplayName(senderKey, senderName)
            val toastText = if (eventType == ReactionHistoryStore.EVENT_CHANGED) {
                String.format(Utils.getString(R.string.reaction_history_toast_changed), who, oldEmoji, newEmoji)
            } else {
                String.format(Utils.getString(R.string.reaction_history_toast_removed), who, oldEmoji)
            }
            mainHandler.post {
                runCatching { Utils.showToast(toastText, Toast.LENGTH_LONG) }
            }
        }
    }

    private fun showHistoryDialog(activity: Activity, messageRowId: Long, messageKeyId: String?) {
        val entries = ReactionHistoryStore.getInstance().getHistory(messageRowId, messageKeyId)
        if (entries.isEmpty()) return

        val sb = StringBuilder()
        entries.forEachIndexed { idx, item ->
            if (idx > 0) sb.append("\n\n")
            val who = formatDisplayName(item.senderKey, item.senderName)
            val time = DateFormat.format("dd MMM · HH:mm", item.timestamp).toString()
            val action = if (item.eventType == ReactionHistoryStore.EVENT_CHANGED) {
                String.format(
                    Utils.getString(R.string.reaction_history_entry_changed),
                    item.oldEmoji,
                    item.newEmoji
                )
            } else {
                String.format(
                    Utils.getString(R.string.reaction_history_entry_removed),
                    item.oldEmoji
                )
            }
            sb.append("• ").append(who).append(" · ").append(time).append("\n- ").append(action)
        }

        mainHandler.post {
            if (activity.isFinishing || activity.isDestroyed) return@post
            AlertDialog.Builder(activity)
                .setTitle(Utils.getString(R.string.reaction_history_dialog_title))
                .setMessage(sb.toString())
                .setPositiveButton(android.R.string.ok, null)
                .setNeutralButton(Utils.getString(R.string.reaction_history_clear_message)) { _, _ ->
                    ReactionHistoryStore.getInstance().clearMessageHistory(messageRowId, messageKeyId)
                }
                .show()
        }
    }

    private fun queryAddOnMeta(db: SQLiteDatabase, addOnRowId: Long): AddOnMeta? {
        return runCatching {
            db.rawQuery(
                """
                SELECT _id, parent_message_row_id, sender_jid_row_id, chat_row_id, from_me, timestamp
                FROM $TABLE_ADD_ON WHERE _id = ? LIMIT 1
                """.trimIndent(),
                arrayOf(addOnRowId.toString())
            ).use { c ->
                if (!c.moveToFirst()) null else AddOnMeta(
                    addOnRowId = c.getLong(0),
                    parentRowId = c.getLong(1),
                    senderJidRowId = c.getLong(2),
                    chatRowId = c.getLong(3),
                    fromMe = c.getInt(4),
                    timestamp = c.getLong(5)
                )
            }
        }.getOrNull()
    }

    private fun queryExistingReaction(db: SQLiteDatabase, addOnRowId: Long): String {
        return runCatching {
            db.rawQuery(
                "SELECT reaction FROM $TABLE_REACTION WHERE message_add_on_row_id = ? LIMIT 1",
                arrayOf(addOnRowId.toString())
            ).use { c ->
                if (c.moveToFirst()) c.getString(0).orEmpty().trim() else ""
            }
        }.getOrDefault("")
    }

    private fun queryPreviousActiveReactionForSender(
        db: SQLiteDatabase,
        meta: AddOnMeta,
        excludeAddOnRowId: Long
    ): String {
        return runCatching {
            db.rawQuery(
                """
                SELECT r.reaction
                FROM $TABLE_ADD_ON a
                INNER JOIN $TABLE_REACTION r ON r.message_add_on_row_id = a._id
                WHERE a.parent_message_row_id = ?
                  AND a.from_me = ?
                  AND a.sender_jid_row_id = ?
                  AND a._id != ?
                  AND r.reaction IS NOT NULL AND r.reaction != ''
                ORDER BY a._id DESC LIMIT 1
                """.trimIndent(),
                arrayOf(
                    meta.parentRowId.toString(),
                    meta.fromMe.toString(),
                    meta.senderJidRowId.toString(),
                    excludeAddOnRowId.toString()
                )
            ).use { c ->
                if (c.moveToFirst()) c.getString(0).orEmpty().trim() else ""
            }
        }.getOrDefault("")
    }

    private fun queryMessageKeyId(db: SQLiteDatabase, messageRowId: Long): String? {
        return runCatching {
            db.rawQuery(
                "SELECT key_id FROM message WHERE _id = ? LIMIT 1",
                arrayOf(messageRowId.toString())
            ).use { c ->
                if (c.moveToFirst()) c.getString(0)?.takeIf { it.isNotBlank() } else null
            }
        }.getOrNull()
    }

    private fun resolveSender(db: SQLiteDatabase, meta: AddOnMeta): Pair<String, String?> {
        if (meta.fromMe == 1) return SENDER_ME to null

        var rawJid = queryJidRawString(db, meta.senderJidRowId)
        if (rawJid.isNullOrBlank() && meta.chatRowId > 0L) {
            rawJid = runCatching {
                db.rawQuery(
                    """
                    SELECT j.raw_string FROM chat c
                    INNER JOIN jid j ON j._id = c.jid_row_id
                    WHERE c._id = ? LIMIT 1
                    """.trimIndent(),
                    arrayOf(meta.chatRowId.toString())
                ).use { c -> if (c.moveToFirst()) c.getString(0) else null }
            }.getOrNull()
        }

        if (rawJid.isNullOrBlank()) return "unknown" to null

        var lookupJid = rawJid
        if (rawJid.endsWith("@lid")) {
            val mapped = runCatching {
                db.rawQuery(
                    """
                    SELECT j2.raw_string FROM jid_map m
                    INNER JOIN jid j1 ON j1._id = m.lid_row_id
                    INNER JOIN jid j2 ON j2._id = m.jid_row_id
                    WHERE j1.raw_string = ? LIMIT 1
                    """.trimIndent(),
                    arrayOf(rawJid)
                ).use { c -> if (c.moveToFirst()) c.getString(0) else null }
            }.getOrNull()
            if (!mapped.isNullOrBlank()) lookupJid = mapped
        }

        val name = lookupContactName(lookupJid) ?: lookupJid.substringBefore("@")
        return lookupJid to name
    }

    private fun queryJidRawString(db: SQLiteDatabase, jidRowId: Long): String? {
        if (jidRowId <= 0L) return null
        return runCatching {
            db.rawQuery(
                "SELECT raw_string FROM jid WHERE _id = ? LIMIT 1",
                arrayOf(jidRowId.toString())
            ).use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull()
    }

    private fun lookupContactName(rawJid: String): String? {
        return runCatching {
            val userJid = FMessageWpp.UserJid(rawJid)
            if (userJid.isNull) return@runCatching null
            WppCore.getContactName(userJid).takeIf { it.isNotBlank() && !it.contains("@") }
                ?: WppCore.getWppContactName(userJid).takeIf { it.isNotBlank() && !it.contains("@") }
        }.getOrNull()
    }

    private fun formatDisplayName(senderKey: String, storedName: String?): String {
        if (senderKey == SENDER_ME) return Utils.getString(R.string.reaction_history_you)
        if (!storedName.isNullOrBlank() && !storedName.contains("@")) return storedName
        return lookupContactName(senderKey) ?: senderKey.substringBefore("@")
    }

    private fun isMsgStoreDatabase(path: String?): Boolean {
        if (path.isNullOrBlank()) return false
        return path.endsWith("/msgstore.db") || path.endsWith("msgstore.db")
    }

    private inline fun runGuarded(block: () -> Unit) {
        if (inHook.get() == true) return
        inHook.set(true)
        try {
            block()
        } catch (t: Throwable) {
            logDebug("ReactionHistory hook error", t)
        } finally {
            inHook.set(false)
        }
    }

    override fun getPluginName(): String = "Reaction History"
}
