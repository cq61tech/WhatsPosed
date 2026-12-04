package com.wmods.wppenhacer.xposed.features.others

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import android.os.Handler
import android.os.Looper
import android.view.Menu
import android.widget.Toast
import com.wmods.wppenhacer.R
import com.wmods.wppenhacer.xposed.core.Feature
import com.wmods.wppenhacer.xposed.core.WppCore
import com.wmods.wppenhacer.xposed.core.components.FMessageWpp
import com.wmods.wppenhacer.xposed.core.db.MessageStore
import com.wmods.wppenhacer.xposed.core.devkit.Unobfuscator
import com.wmods.wppenhacer.xposed.utils.Utils
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.max

class ChatStats(classLoader: ClassLoader, preferences: SharedPreferences) :
    Feature(classLoader, preferences) {

    private data class StatsResult(
        val chatTitle: String,
        val total: Long,
        val sent: Long,
        val received: Long,
        val firstTs: Long,
        val lastTs: Long,
        val textCount: Long,
        val imageCount: Long,
        val videoCount: Long,
        val audioCount: Long,
        val stickerCount: Long,
        val docCount: Long,
        val topSenders: List<Pair<String, Long>>
    )

    private val mainHandler = Handler(Looper.getMainLooper())

    override fun doHook() {
        if (!xprefs.getBoolean("chat_stats", false)) return

        val onCreateMenuConversationMethod = Unobfuscator.loadOnCreatedMenuConversation(classLoader)
        onCreateMenuConversationMethod.hook {
            after {
                try {
                    val menu = args[0] as Menu
                    if (menu.findItem(R.string.chat_stats_menu) != null) return@after
                    val menuItem = menu.add(0, R.string.chat_stats_menu, 0, R.string.chat_stats_menu)
                    menuItem.setOnMenuItemClickListener {
                        val activity = WppCore.getCurrentActivity() ?: return@setOnMenuItemClickListener false
                        loadAndShowStats(activity)
                        true
                    }
                } catch (e: Exception) {
                    logDebug(e)
                }
            }
        }
    }

    private fun loadAndShowStats(activity: Activity) {
        val userJid = WppCore.getCurrentUserJid()
        if (userJid == null || userJid.isNull) {
            Utils.showToast(Utils.getString(R.string.chat_stats_no_data), Toast.LENGTH_SHORT)
            return
        }
        val rawJid = userJid.phoneRawString?.takeIf { it.isNotEmpty() }
            ?: userJid.userRawString?.takeIf { it.isNotEmpty() }
            ?: return

        val title = WppCore.getCurrentChatTitle()?.takeIf { it.isNotBlank() }
            ?: runCatching { WppCore.getContactName(userJid) }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: rawJid.substringBefore("@")

        Utils.databaseExecutor.execute {
            val stats = computeStats(rawJid, title)
            mainHandler.post {
                if (activity.isFinishing || activity.isDestroyed) return@post
                if (stats == null || stats.total == 0L) {
                    Utils.showToast(Utils.getString(R.string.chat_stats_no_data), Toast.LENGTH_SHORT)
                    return@post
                }
                showStatsDialog(activity, stats)
            }
        }
    }

    private fun computeStats(rawJid: String, chatTitle: String): StatsResult? {
        val db = MessageStore.getInstance().getDatabase() ?: return null
        val chatIds = resolveChatRowIds(db, rawJid)
        if (chatIds.isEmpty()) return null
        val inClause = chatIds.joinToString(",")

        var total = 0L
        var sent = 0L
        var received = 0L
        var firstTs = 0L
        var lastTs = 0L
        var textCount = 0L
        var imageCount = 0L
        var videoCount = 0L
        var audioCount = 0L
        var stickerCount = 0L
        var docCount = 0L

        val aggSql = """
            SELECT
                COUNT(*),
                COALESCE(SUM(CASE WHEN from_me = 1 THEN 1 ELSE 0 END), 0),
                COALESCE(SUM(CASE WHEN from_me = 0 THEN 1 ELSE 0 END), 0),
                COALESCE(MIN(CASE WHEN timestamp > 0 THEN timestamp ELSE NULL END), 0),
                COALESCE(MAX(CASE WHEN timestamp > 0 THEN timestamp ELSE NULL END), 0),
                COALESCE(SUM(CASE WHEN message_type = 0 THEN 1 ELSE 0 END), 0),
                COALESCE(SUM(CASE WHEN message_type IN (1, 42) THEN 1 ELSE 0 END), 0),
                COALESCE(SUM(CASE WHEN message_type IN (3, 43, 81) THEN 1 ELSE 0 END), 0),
                COALESCE(SUM(CASE WHEN message_type IN (2, 82) THEN 1 ELSE 0 END), 0),
                COALESCE(SUM(CASE WHEN message_type = 20 THEN 1 ELSE 0 END), 0),
                COALESCE(SUM(CASE WHEN message_type = 9 THEN 1 ELSE 0 END), 0)
            FROM message
            WHERE chat_row_id IN ($inClause) AND message_type != 7
        """.trimIndent()

        runCatching {
            db.rawQuery(aggSql, null).use { c ->
                if (c.moveToFirst()) {
                    total = c.getLong(0)
                    sent = c.getLong(1)
                    received = c.getLong(2)
                    firstTs = c.getLong(3)
                    lastTs = c.getLong(4)
                    textCount = c.getLong(5)
                    imageCount = c.getLong(6)
                    videoCount = c.getLong(7)
                    audioCount = c.getLong(8)
                    stickerCount = c.getLong(9)
                    docCount = c.getLong(10)
                }
            }
        }.onFailure { logDebug(it) }

        val topSenders = mutableListOf<Pair<String, Long>>()
        if (rawJid.endsWith("@g.us") && total > 0L) {
            val topSql = """
                SELECT from_me, COALESCE(sender_jid_row_id, 0) AS sjid, COUNT(*) AS cnt
                FROM message
                WHERE chat_row_id IN ($inClause) AND message_type != 7
                GROUP BY from_me, sjid
                ORDER BY cnt DESC
                LIMIT 5
            """.trimIndent()

            runCatching {
                db.rawQuery(topSql, null).use { c ->
                    while (c.moveToNext()) {
                        val fromMe = c.getInt(0) == 1
                        val senderJidRowId = c.getLong(1)
                        val count = c.getLong(2)
                        val name = if (fromMe) {
                            Utils.getString(R.string.reaction_history_you)
                        } else {
                            resolveSenderName(db, senderJidRowId)
                        }
                        topSenders.add(name to count)
                    }
                }
            }.onFailure { logDebug(it) }
        }

        return StatsResult(
            chatTitle = chatTitle,
            total = total,
            sent = sent,
            received = received,
            firstTs = firstTs,
            lastTs = lastTs,
            textCount = textCount,
            imageCount = imageCount,
            videoCount = videoCount,
            audioCount = audioCount,
            stickerCount = stickerCount,
            docCount = docCount,
            topSenders = topSenders
        )
    }

    private fun resolveChatRowIds(db: SQLiteDatabase, rawJid: String): List<Long> {
        val result = mutableListOf<Long>()
        val sql = """
            WITH resolved(jid_row_id) AS (
                SELECT _id FROM jid WHERE raw_string=?
                UNION
                SELECT jm.jid_row_id FROM jid_map jm
                INNER JOIN jid j ON j._id = jm.lid_row_id
                WHERE j.raw_string=?
                UNION
                SELECT jm.lid_row_id FROM jid_map jm
                INNER JOIN jid j ON j._id = jm.jid_row_id
                WHERE j.raw_string=?
            )
            SELECT _id FROM chat WHERE jid_row_id IN (SELECT jid_row_id FROM resolved)
        """.trimIndent()

        runCatching {
            db.rawQuery(sql, arrayOf(rawJid, rawJid, rawJid)).use { c ->
                while (c.moveToNext()) {
                    result.add(c.getLong(0))
                }
            }
        }.onFailure { logDebug(it) }
        return result
    }

    private fun resolveSenderName(db: SQLiteDatabase, jidRowId: Long): String {
        if (jidRowId <= 0L) return "?"
        val raw = runCatching {
            db.rawQuery("SELECT raw_string FROM jid WHERE _id = ? LIMIT 1", arrayOf(jidRowId.toString()))
                .use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull() ?: return "?"

        var lookupJid = raw
        if (raw.endsWith("@lid")) {
            val mapped = runCatching {
                db.rawQuery(
                    """
                    SELECT j2.raw_string FROM jid_map m
                    INNER JOIN jid j1 ON j1._id = m.lid_row_id
                    INNER JOIN jid j2 ON j2._id = m.jid_row_id
                    WHERE j1.raw_string = ? LIMIT 1
                    """.trimIndent(),
                    arrayOf(raw)
                ).use { c -> if (c.moveToFirst()) c.getString(0) else null }
            }.getOrNull()
            if (!mapped.isNullOrBlank()) lookupJid = mapped
        }

        val resolved = runCatching {
            val uj = FMessageWpp.UserJid(lookupJid)
            if (uj.isNull) return@runCatching null
            WppCore.getContactName(uj).takeIf { it.isNotBlank() && !it.contains("@") }
                ?: WppCore.getWppContactName(uj).takeIf { it.isNotBlank() && !it.contains("@") }
        }.getOrNull()

        return resolved ?: lookupJid.substringBefore("@")
    }

    private fun showStatsDialog(activity: Activity, s: StatsResult) {
        val nf = NumberFormat.getIntegerInstance(Locale.getDefault())
        val df = SimpleDateFormat("dd MMM yyyy", Locale.getDefault())
        val sentPct = if (s.total > 0) (s.sent * 100 / s.total) else 0L
        val recvPct = if (s.total > 0) (s.received * 100 / s.total) else 0L

        val days = if (s.firstTs > 0 && s.lastTs >= s.firstTs) {
            max(1L, (s.lastTs - s.firstTs) / 86_400_000L + 1L)
        } else 1L
        val avgPerDay = String.format(Locale.getDefault(), "%.1f", s.total.toDouble() / days.toDouble())

        val sb = StringBuilder()
        sb.append(Utils.getString(R.string.chat_stats_total)).append(": ").append(nf.format(s.total)).append("\n")
        sb.append("• ").append(Utils.getString(R.string.chat_stats_sent)).append(": ")
            .append(nf.format(s.sent)).append(" (%").append(sentPct).append(")\n")
        sb.append("• ").append(Utils.getString(R.string.chat_stats_received)).append(": ")
            .append(nf.format(s.received)).append(" (%").append(recvPct).append(")\n")
        sb.append("• ").append(Utils.getString(R.string.chat_stats_daily_avg)).append(": ")
            .append(avgPerDay).append("\n")

        if (s.firstTs > 0L) {
            sb.append("\n")
            sb.append(Utils.getString(R.string.chat_stats_first_msg)).append(": ")
                .append(df.format(Date(s.firstTs))).append("\n")
            sb.append(Utils.getString(R.string.chat_stats_last_msg)).append(": ")
                .append(df.format(Date(s.lastTs))).append("\n")
        }

        sb.append("\n").append(Utils.getString(R.string.chat_stats_breakdown)).append("\n")
        sb.append("• ").append(Utils.getString(R.string.chat_stats_text)).append(": ").append(nf.format(s.textCount)).append("\n")
        sb.append("• ").append(Utils.getString(R.string.chat_stats_photos)).append(": ").append(nf.format(s.imageCount)).append("\n")
        sb.append("• ").append(Utils.getString(R.string.chat_stats_videos)).append(": ").append(nf.format(s.videoCount)).append("\n")
        sb.append("• ").append(Utils.getString(R.string.chat_stats_audio)).append(": ").append(nf.format(s.audioCount)).append("\n")
        sb.append("• ").append(Utils.getString(R.string.chat_stats_stickers)).append(": ").append(nf.format(s.stickerCount)).append("\n")
        sb.append("• ").append(Utils.getString(R.string.chat_stats_docs)).append(": ").append(nf.format(s.docCount))

        if (s.topSenders.isNotEmpty()) {
            sb.append("\n\n").append(Utils.getString(R.string.chat_stats_top_senders)).append("\n")
            s.topSenders.forEachIndexed { idx, (name, cnt) ->
                val pct = if (s.total > 0) (cnt * 100 / s.total) else 0L
                sb.append("${idx + 1}. $name — ${nf.format(cnt)} (%$pct)")
                if (idx < s.topSenders.lastIndex) sb.append("\n")
            }
        }

        val summaryText = sb.toString()
        AlertDialog.Builder(activity)
            .setTitle("${Utils.getString(R.string.chat_stats_dialog_title)} · ${s.chatTitle}")
            .setMessage(summaryText)
            .setNeutralButton(R.string.chat_stats_copy) { _, _ ->
                runCatching {
                    val cm = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("ChatStats", "${s.chatTitle}\n\n$summaryText"))
                    Utils.showToast(Utils.getString(R.string.chat_stats_copied), Toast.LENGTH_SHORT)
                }
            }
            .setPositiveButton(android.R.string.ok, null)
            .show()
    }

    override fun getPluginName(): String = "Chat Stats"
}
