package com.wmods.wppenhacer.xposed.features.privacy

import android.animation.ObjectAnimator
import android.animation.ValueAnimator
import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.ContentValues
import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.util.Base64
import android.util.TypedValue
import android.view.Gravity
import android.view.Menu
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.highcapable.kavaref.KavaRef.Companion.resolve
import com.highcapable.yukihookapi.extension.kavaref.hook
import com.wmods.wppenhacer.R
import com.wmods.wppenhacer.xposed.core.Feature
import com.wmods.wppenhacer.xposed.core.WppCore
import com.wmods.wppenhacer.xposed.core.components.FMessageWpp
import com.wmods.wppenhacer.xposed.core.db.MessageStore
import com.wmods.wppenhacer.xposed.core.devkit.Unobfuscator
import com.wmods.wppenhacer.xposed.utils.Utils
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.text.SimpleDateFormat
import java.util.Arrays
import java.util.Date
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class GhostRoom(classLoader: ClassLoader, preferences: SharedPreferences) :
    Feature(classLoader, preferences) {

    companion object {
        private const val PROTO_PREFIX = "\u25C8WP-G1:"
        private const val TAG_HELLO = "${PROTO_PREFIX}H:"
        private const val TAG_ACK = "${PROTO_PREFIX}A:"
        private const val TAG_MSG = "${PROTO_PREFIX}M:"
        private const val TAG_BURN = "${PROTO_PREFIX}X"
        private const val GCM_IV_LEN = 12
        private const val GCM_TAG_BITS = 128
        private const val B64_FLAGS = Base64.NO_WRAP or Base64.URL_SAFE or Base64.NO_PADDING
        private const val CIPHER_GLYPHS = "0123456789ABCDEF\u25C8\u25C9\u25CA\u2592\u2593"
    }

    private enum class SessionState { IDLE, AWAITING_ACK, CONNECTED, PSK_ONLY }

    private data class GhostMessage(
        val text: String,
        val fromMe: Boolean,
        val timestamp: Long,
        var animated: Boolean = false
    )

    private class GhostSession(
        val canonicalKey: String,
        @Volatile var sendJid: String,
        @Volatile var displayName: String,
        var nativeJid: Any? = null
    ) {
        @Volatile var state: SessionState = SessionState.IDLE
        @Volatile var localKeyPair: KeyPair? = null
        @Volatile var ecdhSecret: ByteArray? = null
        @Volatile var passphrase: String? = null
        @Volatile var aesKey: ByteArray? = null
        val messages = CopyOnWriteArrayList<GhostMessage>()

        fun recomputeKey() {
            val secret = ecdhSecret
            val pass = passphrase?.takeIf { it.isNotEmpty() }
            val md = MessageDigest.getInstance("SHA-256")
            when {
                secret != null && pass != null -> {
                    md.update(secret)
                    md.update(":WP-GHOST-PSK:".toByteArray(Charsets.UTF_8))
                    md.update(pass.toByteArray(Charsets.UTF_8))
                    aesKey = md.digest()
                    state = SessionState.CONNECTED
                }
                secret != null -> {
                    md.update(secret)
                    md.update(":WP-GHOST-V1".toByteArray(Charsets.UTF_8))
                    aesKey = md.digest()
                    state = SessionState.CONNECTED
                }
                pass != null -> {
                    md.update("WP-GHOST-ROOM-PSK:".toByteArray(Charsets.UTF_8))
                    md.update(canonicalKey.toByteArray(Charsets.UTF_8))
                    md.update(":".toByteArray(Charsets.UTF_8))
                    md.update(pass.toByteArray(Charsets.UTF_8))
                    aesKey = md.digest()
                    state = SessionState.PSK_ONLY
                }
                else -> {
                    aesKey?.let { Arrays.fill(it, 0.toByte()) }
                    aesKey = null
                    if (state != SessionState.AWAITING_ACK) state = SessionState.IDLE
                }
            }
        }

        fun wipe() {
            ecdhSecret?.let { Arrays.fill(it, 0.toByte()) }
            aesKey?.let { Arrays.fill(it, 0.toByte()) }
            ecdhSecret = null
            aesKey = null
            localKeyPair = null
            passphrase = null
            state = SessionState.IDLE
            messages.clear()
        }
    }

    private val sessions = ConcurrentHashMap<String, GhostSession>()
    private val seenPayloads = LinkedHashSet<String>()
    private val mainHandler = Handler(Looper.getMainLooper())
    private val secureRandom = SecureRandom()
    private val inDbHook = ThreadLocal.withInitial { false }

    @Volatile private var activeDialog: Dialog? = null
    @Volatile private var activeChatKey: String? = null
    @Volatile private var activeRefreshCallback: (() -> Unit)? = null

    override fun doHook() {
        if (!xprefs.getBoolean("ghost_room", false)) return

        hookConversationMenu()
        hookIncomingMessages()
    }

    private fun hookConversationMenu() {
        val onCreateMenuConversationMethod = Unobfuscator.loadOnCreatedMenuConversation(classLoader)
        onCreateMenuConversationMethod.hook {
            after {
                try {
                    val menu = args[0] as Menu
                    if (menu.findItem(R.string.ghost_room_menu) != null) return@after
                    val item = menu.add(0, R.string.ghost_room_menu, 0, R.string.ghost_room_menu)
                    item.setOnMenuItemClickListener {
                        val activity = WppCore.getCurrentActivity() ?: return@setOnMenuItemClickListener false
                        openGhostRoomForCurrentChat(activity)
                        true
                    }
                } catch (e: Exception) {
                    logDebug(e)
                }
            }
        }
    }

    private fun hookIncomingMessages() {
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
                if (table != "message" || !isMsgStore(db.path)) return@before
                val values = args.getOrNull(2) as? ContentValues ?: return@before
                val fromMe = values.getAsInteger("from_me") ?: 0
                if (fromMe == 1) return@before
                val text = values.getAsString("text_data") ?: return@before
                if (!text.startsWith(PROTO_PREFIX)) return@before
                val chatRowId = values.getAsLong("chat_row_id") ?: return@before
                val ts = values.getAsLong("timestamp")?.takeIf { it > 0L } ?: System.currentTimeMillis()
                runGuarded {
                    val rawJid = resolveRawJidByChatRowId(db, chatRowId) ?: return@runGuarded
                    val canonical = resolveCanonicalKey(db, rawJid)
                    val displayName = resolveDisplayName(canonical)
                    handleProtocolPacket(canonical, rawJid, displayName, text.trim(), ts)
                }
            }
        }
    }

    private fun handleProtocolPacket(
        canonicalKey: String,
        replyJid: String,
        displayName: String,
        payload: String,
        timestamp: Long
    ) {
        val dedupKey = "$canonicalKey|$payload"
        synchronized(seenPayloads) {
            if (!seenPayloads.add(dedupKey)) return
            if (seenPayloads.size > 250) {
                val it = seenPayloads.iterator()
                if (it.hasNext()) {
                    it.next()
                    it.remove()
                }
            }
        }

        when {
            payload.startsWith(TAG_HELLO) -> {
                val peerPubB64 = payload.removePrefix(TAG_HELLO).trim()
                val peerPubBytes = runCatching { Base64.decode(peerPubB64, B64_FLAGS) }.getOrNull() ?: return
                val myPair = generateEcdhKeyPair() ?: return
                val secret = deriveEcdhSecret(myPair, peerPubBytes) ?: return

                val session = getOrCreateSession(canonicalKey, replyJid, displayName)
                session.localKeyPair = myPair
                session.ecdhSecret = secret
                session.recomputeKey()

                val ackPacket = TAG_ACK + Base64.encodeToString(myPair.public.encoded, B64_FLAGS)
                Utils.databaseExecutor.execute {
                    WppCore.sendRawMessageSilent(replyJid, ackPacket)
                }

                mainHandler.post {
                    Utils.showToast(
                        String.format(Utils.getString(R.string.ghost_room_toast_paired), displayName),
                        Toast.LENGTH_SHORT
                    )
                    notifyUiIfActive(canonicalKey)
                }
            }

            payload.startsWith(TAG_ACK) -> {
                val peerPubB64 = payload.removePrefix(TAG_ACK).trim()
                val peerPubBytes = runCatching { Base64.decode(peerPubB64, B64_FLAGS) }.getOrNull() ?: return
                val session = sessions[canonicalKey] ?: return
                val myPair = session.localKeyPair ?: return
                val secret = deriveEcdhSecret(myPair, peerPubBytes) ?: return
                session.ecdhSecret = secret
                session.recomputeKey()

                mainHandler.post {
                    Utils.showToast(
                        String.format(Utils.getString(R.string.ghost_room_toast_paired), session.displayName),
                        Toast.LENGTH_SHORT
                    )
                    notifyUiIfActive(canonicalKey)
                }
            }

            payload.startsWith(TAG_MSG) -> {
                val session = sessions[canonicalKey] ?: return
                val key = session.aesKey ?: return
                val encB64 = payload.removePrefix(TAG_MSG).trim()
                val plain = decryptAesGcm(key, encB64) ?: return
                session.messages.add(GhostMessage(plain, fromMe = false, timestamp = timestamp, animated = false))
                mainHandler.post {
                    if (activeChatKey == canonicalKey && activeDialog?.isShowing == true) {
                        activeRefreshCallback?.invoke()
                    } else {
                        Utils.showToast(
                            String.format(Utils.getString(R.string.ghost_room_toast_incoming), session.displayName),
                            Toast.LENGTH_SHORT
                        )
                    }
                }
            }

            payload == TAG_BURN -> {
                val session = sessions.remove(canonicalKey)
                session?.wipe()
                mainHandler.post {
                    Utils.showToast(Utils.getString(R.string.ghost_room_toast_burned), Toast.LENGTH_SHORT)
                    if (activeChatKey == canonicalKey) {
                        activeDialog?.dismiss()
                        activeDialog = null
                        activeChatKey = null
                        activeRefreshCallback = null
                    }
                }
            }
        }
    }

    private fun openGhostRoomForCurrentChat(activity: Activity) {
        val userJid = WppCore.getCurrentUserJid()
        if (userJid == null || userJid.isNull) {
            Utils.showToast(Utils.getString(R.string.ghost_room_no_chat), Toast.LENGTH_SHORT)
            return
        }
        val rawJid = userJid.phoneRawString?.takeIf { it.isNotEmpty() }
            ?: userJid.userRawString?.takeIf { it.isNotEmpty() }
            ?: return
        val db = MessageStore.getInstance().getDatabase()
        val canonicalKey = if (db != null) resolveCanonicalKey(db, rawJid) else rawJid
        val displayName = WppCore.getCurrentChatTitle()?.takeIf { it.isNotBlank() }
            ?: resolveDisplayName(canonicalKey)

        val session = getOrCreateSession(canonicalKey, rawJid, displayName)
        session.nativeJid = userJid.phoneJid ?: userJid.userJid
        showObsidianDialog(activity, session)
    }

    private fun showObsidianDialog(activity: Activity, session: GhostSession) {
        activeDialog?.dismiss()

        val dialog = Dialog(activity, android.R.style.Theme_DeviceDefault_NoActionBar)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.window?.apply {
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
            setBackgroundDrawable(android.graphics.drawable.ColorDrawable(Color.BLACK))
            addFlags(WindowManager.LayoutParams.FLAG_SECURE)
            clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN)
            addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
            statusBarColor = Color.BLACK
            navigationBarColor = Color.BLACK
        }

        val dp = { v: Int -> Utils.dipToPixels(v) }
        val resIdStatus = activity.resources.getIdentifier("status_bar_height", "dimen", "android")
        val fallbackTop = if (resIdStatus > 0) activity.resources.getDimensionPixelSize(resIdStatus) else dp(28)
        val resIdNav = activity.resources.getIdentifier("navigation_bar_height", "dimen", "android")
        val fallbackBot = if (resIdNav > 0) activity.resources.getDimensionPixelSize(resIdNav) else dp(20)

        val bgBlack = Color.BLACK
        val surface = Color.parseColor("#0D0D0D")
        val surfaceAlt = Color.parseColor("#161616")
        val divider = Color.parseColor("#222222")
        val txtPrimary = Color.parseColor("#F2F2F2")
        val txtSecondary = Color.parseColor("#7A7A7A")

        val rootLayout = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(bgBlack)
            setPadding(dp(16), fallbackTop + dp(14), dp(16), fallbackBot + dp(14))
            setOnApplyWindowInsetsListener { v, insets ->
                val topI: Int
                val botI: Int
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                    val sys = insets.getInsets(
                        android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.ime()
                    )
                    topI = sys.top
                    botI = sys.bottom
                } else {
                    @Suppress("DEPRECATION")
                    topI = insets.systemWindowInsetTop
                    @Suppress("DEPRECATION")
                    botI = insets.systemWindowInsetBottom
                }
                v.setPadding(
                    dp(16),
                    maxOf(topI, fallbackTop) + dp(12),
                    dp(16),
                    maxOf(botI, fallbackBot) + dp(12)
                )
                insets
            }
        }

        // Sade, sessiz ust bar (AMOLED siyah)
        val topRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(2), dp(2), dp(10))
        }

        val statusDot = View(activity).apply {
            layoutParams = LinearLayout.LayoutParams(dp(7), dp(7)).apply {
                marginEnd = dp(10)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(txtSecondary)
            }
        }

        val titleCol = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val titleTv = TextView(activity).apply {
            text = session.displayName
            setTextColor(txtPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            maxLines = 1
        }
        val statusTv = TextView(activity).apply {
            setTextColor(txtSecondary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.DEFAULT
        }
        titleCol.addView(titleTv)
        titleCol.addView(statusTv)

        val closeBtn = createPillButton(
            activity,
            "\u2715",
            fill = surface,
            stroke = divider,
            textColor = txtSecondary
        ) {
            burnAndClose(session, sendBurnSignal = session.aesKey != null)
        }

        topRow.addView(statusDot)
        topRow.addView(titleCol)
        topRow.addView(closeBtn)
        rootLayout.addView(topRow)

        // Kompakt islem satiri
        val actionsRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }

        val signalBtn = createPillButton(
            activity,
            Utils.getString(R.string.ghost_room_send_signal),
            fill = surface,
            stroke = divider,
            textColor = txtPrimary
        ) {
            initiateHandshake(session)
        }

        val passBtn = createPillButton(
            activity,
            Utils.getString(R.string.ghost_room_passphrase),
            fill = surface,
            stroke = divider,
            textColor = txtPrimary
        ) {
            promptPassphrase(activity, session)
        }

        val burnBtn = createPillButton(
            activity,
            Utils.getString(R.string.ghost_room_burn_exit),
            fill = surface,
            stroke = divider,
            textColor = Color.parseColor("#C95B5B")
        ) {
            burnAndClose(session, sendBurnSignal = session.aesKey != null)
        }

        actionsRow.addView(signalBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
        actionsRow.addView(passBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { marginEnd = dp(8) })
        actionsRow.addView(burnBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        rootLayout.addView(actionsRow)

        // Ince ayirici cizgi
        rootLayout.addView(View(activity).apply {
            setBackgroundColor(divider)
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1).coerceAtLeast(1))
        })

        // Mesaj alani (bosken sade siyah, yapay yazi yok)
        val scrollView = ScrollView(activity).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            ).apply {
                topMargin = dp(8)
                bottomMargin = dp(8)
            }
            isFillViewport = true
        }
        val messagesContainer = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(2), dp(8), dp(2), dp(8))
        }
        scrollView.addView(messagesContainer)
        rootLayout.addView(scrollView)

        // Alt mesaj kutusu
        val inputRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = glassCard(fillColor = surface, strokeColor = divider, radiusDp = 22)
            setPadding(dp(14), dp(5), dp(6), dp(5))
        }

        val inputEt = EditText(activity).apply {
            hint = Utils.getString(R.string.ghost_room_input_hint)
            setHintTextColor(txtSecondary)
            setTextColor(txtPrimary)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT
            background = null
            maxLines = 4
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        val sendBtn = createPillButton(
            activity,
            "\u2191",
            fill = txtPrimary,
            stroke = txtPrimary,
            textColor = Color.BLACK
        ) {
            val plain = inputEt.text?.toString()?.trim().orEmpty()
            if (plain.isEmpty()) return@createPillButton
            val key = session.aesKey
            if (key == null) {
                Utils.showToast(Utils.getString(R.string.ghost_room_need_key), Toast.LENGTH_SHORT)
                return@createPillButton
            }
            val encrypted = encryptAesGcm(key, plain) ?: return@createPillButton
            inputEt.setText("")
            val packet = TAG_MSG + encrypted
            session.messages.add(GhostMessage(plain, fromMe = true, timestamp = System.currentTimeMillis(), animated = false))
            activeRefreshCallback?.invoke()
            Utils.databaseExecutor.execute {
                val ok = WppCore.sendRawMessageSilent(session.sendJid, packet, session.nativeJid)
                if (!ok) {
                    mainHandler.post {
                        Utils.showToast(Utils.getString(R.string.ghost_room_send_failed), Toast.LENGTH_SHORT)
                    }
                }
            }
        }

        inputRow.addView(inputEt)
        inputRow.addView(sendBtn)
        rootLayout.addView(inputRow)

        val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())

        fun refreshUi() {
            val dotColor = when (session.state) {
                SessionState.CONNECTED, SessionState.PSK_ONLY -> txtPrimary
                SessionState.AWAITING_ACK -> Color.parseColor("#9A9A9A")
                SessionState.IDLE -> Color.parseColor("#444444")
            }
            (statusDot.background as? GradientDrawable)?.setColor(dotColor)

            statusTv.text = when (session.state) {
                SessionState.CONNECTED -> Utils.getString(R.string.ghost_room_status_connected)
                SessionState.PSK_ONLY -> Utils.getString(R.string.ghost_room_status_psk)
                SessionState.AWAITING_ACK -> Utils.getString(R.string.ghost_room_status_waiting)
                SessionState.IDLE -> Utils.getString(R.string.ghost_room_status_idle)
            }

            messagesContainer.removeAllViews()
            for (msg in session.messages) {
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = if (msg.fromMe) Gravity.END else Gravity.START
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(6) }
                }
                val bubble = LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    background = glassCard(
                        fillColor = if (msg.fromMe) surfaceAlt else surface,
                        strokeColor = divider,
                        radiusDp = 14
                    )
                    setPadding(dp(12), dp(8), dp(12), dp(6))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    )
                }
                val bodyTv = TextView(activity).apply {
                    text = msg.text
                    setTextColor(txtPrimary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    typeface = Typeface.DEFAULT
                    maxWidth = (activity.resources.displayMetrics.widthPixels * 0.72f).toInt()
                }
                val metaTv = TextView(activity).apply {
                    text = timeFmt.format(Date(msg.timestamp))
                    setTextColor(txtSecondary)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                    gravity = Gravity.END
                    setPadding(0, dp(2), 0, 0)
                }
                bubble.addView(bodyTv)
                bubble.addView(metaTv)
                row.addView(bubble)
                messagesContainer.addView(row)
            }
            scrollView.post { scrollView.fullScroll(View.FOCUS_DOWN) }
        }

        activeChatKey = session.canonicalKey
        activeDialog = dialog
        activeRefreshCallback = { refreshUi() }

        dialog.setOnDismissListener {
            if (activeDialog === dialog) {
                activeDialog = null
                activeChatKey = null
                activeRefreshCallback = null
            }
        }

        dialog.setContentView(rootLayout)
        refreshUi()
        dialog.show()
        rootLayout.requestApplyInsets()
    }

    private fun initiateHandshake(session: GhostSession) {
        val kp = generateEcdhKeyPair() ?: return
        session.localKeyPair = kp
        session.ecdhSecret = null
        session.state = SessionState.AWAITING_ACK
        val helloPacket = TAG_HELLO + Base64.encodeToString(kp.public.encoded, B64_FLAGS)
        activeRefreshCallback?.invoke()
        Utils.databaseExecutor.execute {
            val ok = WppCore.sendRawMessageSilent(session.sendJid, helloPacket, session.nativeJid)
            mainHandler.post {
                if (ok) {
                    Utils.showToast(Utils.getString(R.string.ghost_room_signal_sent), Toast.LENGTH_SHORT)
                } else {
                    Utils.showToast(Utils.getString(R.string.ghost_room_send_failed), Toast.LENGTH_SHORT)
                }
            }
        }
    }

    private fun promptPassphrase(activity: Activity, session: GhostSession) {
        val et = EditText(activity).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            hint = Utils.getString(R.string.ghost_room_passphrase_hint)
            setText(session.passphrase.orEmpty())
        }
        AlertDialog.Builder(activity)
            .setTitle(R.string.ghost_room_passphrase)
            .setMessage(R.string.ghost_room_passphrase_desc)
            .setView(et)
            .setPositiveButton(android.R.string.ok) { _, _ ->
                session.passphrase = et.text?.toString()?.trim()?.ifEmpty { null }
                session.recomputeKey()
                activeRefreshCallback?.invoke()
            }
            .setNeutralButton(R.string.reaction_history_clear_message) { _, _ ->
                session.passphrase = null
                session.recomputeKey()
                activeRefreshCallback?.invoke()
            }
            .setNegativeButton(android.R.string.cancel, null)
            .show()
    }

    private fun burnAndClose(session: GhostSession, sendBurnSignal: Boolean) {
        val targetJid = session.sendJid
        sessions.remove(session.canonicalKey)
        session.wipe()
        if (sendBurnSignal) {
            Utils.databaseExecutor.execute {
                WppCore.sendRawMessageSilent(targetJid, TAG_BURN, session.nativeJid)
            }
        }
        activeDialog?.dismiss()
        activeDialog = null
        activeChatKey = null
        activeRefreshCallback = null
        Utils.showToast(Utils.getString(R.string.ghost_room_toast_burned), Toast.LENGTH_SHORT)
    }

    private fun animateCipherReveal(tv: TextView, finalText: String) {
        val len = finalText.length.coerceAtMost(48)
        val steps = 4
        for (s in 0 until steps) {
            mainHandler.postDelayed({
                val scrambled = buildString(len) {
                    for (i in 0 until len) {
                        val c = finalText[i]
                        if (c.isWhitespace() || i < (len * s) / steps) {
                            append(c)
                        } else {
                            append(CIPHER_GLYPHS[secureRandom.nextInt(CIPHER_GLYPHS.length)])
                        }
                    }
                }
                tv.text = scrambled
            }, (s * 40).toLong())
        }
        mainHandler.postDelayed({ tv.text = finalText }, (steps * 40 + 20).toLong())
    }

    private fun createPillButton(
        activity: Activity,
        label: String,
        fill: Int,
        stroke: Int,
        textColor: Int,
        onClick: () -> Unit
    ): TextView {
        val dp = { v: Int -> Utils.dipToPixels(v) }
        return TextView(activity).apply {
            text = label
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
            gravity = Gravity.CENTER
            background = glassCard(fill, stroke, 14)
            setPadding(dp(10), dp(8), dp(10), dp(8))
            isClickable = true
            isFocusable = true
            setOnClickListener { onClick() }
        }
    }

    private fun glassCard(fillColor: Int, strokeColor: Int, radiusDp: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = Utils.dipToPixels(radiusDp).toFloat()
            setColor(fillColor)
            setStroke(Utils.dipToPixels(1), strokeColor)
        }
    }

    private fun generateEcdhKeyPair(): KeyPair? {
        return runCatching {
            val kpg = KeyPairGenerator.getInstance("EC")
            kpg.initialize(ECGenParameterSpec("secp256r1"), secureRandom)
            kpg.generateKeyPair()
        }.onFailure { logDebug(it) }.getOrNull()
    }

    private fun deriveEcdhSecret(localPair: KeyPair, peerPublicEncoded: ByteArray): ByteArray? {
        return runCatching {
            val kf = KeyFactory.getInstance("EC")
            val peerPub = kf.generatePublic(X509EncodedKeySpec(peerPublicEncoded))
            val ka = KeyAgreement.getInstance("ECDH")
            ka.init(localPair.private)
            ka.doPhase(peerPub, true)
            ka.generateSecret()
        }.onFailure { logDebug(it) }.getOrNull()
    }

    private fun encryptAesGcm(keyBytes: ByteArray, plaintext: String): String? {
        return runCatching {
            val iv = ByteArray(GCM_IV_LEN)
            secureRandom.nextBytes(iv)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
            val encrypted = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
            val combined = ByteArray(iv.size + encrypted.size)
            System.arraycopy(iv, 0, combined, 0, iv.size)
            System.arraycopy(encrypted, 0, combined, iv.size, encrypted.size)
            Base64.encodeToString(combined, B64_FLAGS)
        }.onFailure { logDebug(it) }.getOrNull()
    }

    private fun decryptAesGcm(keyBytes: ByteArray, b64Payload: String): String? {
        return runCatching {
            val combined = Base64.decode(b64Payload, B64_FLAGS)
            if (combined.size <= GCM_IV_LEN + 16) return null
            val iv = combined.copyOfRange(0, GCM_IV_LEN)
            val ct = combined.copyOfRange(GCM_IV_LEN, combined.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(ct), Charsets.UTF_8)
        }.getOrNull()
    }

    private fun getOrCreateSession(canonicalKey: String, sendJid: String, displayName: String): GhostSession {
        val existing = sessions[canonicalKey]
        if (existing != null) {
            existing.sendJid = sendJid
            if (displayName.isNotBlank()) existing.displayName = displayName
            return existing
        }
        val created = GhostSession(canonicalKey, sendJid, displayName)
        return sessions.putIfAbsent(canonicalKey, created) ?: created
    }

    private fun notifyUiIfActive(canonicalKey: String) {
        if (activeChatKey == canonicalKey && activeDialog?.isShowing == true) {
            activeRefreshCallback?.invoke()
        }
    }

    private fun resolveRawJidByChatRowId(db: SQLiteDatabase, chatRowId: Long): String? {
        return runCatching {
            db.rawQuery(
                "SELECT j.raw_string FROM chat c INNER JOIN jid j ON j._id = c.jid_row_id WHERE c._id = ? LIMIT 1",
                arrayOf(chatRowId.toString())
            ).use { c -> if (c.moveToFirst()) c.getString(0) else null }
        }.getOrNull()
    }

    private fun resolveCanonicalKey(db: SQLiteDatabase, rawJid: String): String {
        if (!rawJid.endsWith("@lid")) return rawJid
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
        return mapped?.takeIf { it.isNotBlank() } ?: rawJid
    }

    private fun resolveDisplayName(rawJid: String): String {
        val resolved = runCatching {
            val uj = FMessageWpp.UserJid(rawJid)
            if (uj.isNull) return@runCatching null
            WppCore.getContactName(uj).takeIf { it.isNotBlank() && !it.contains("@") }
                ?: WppCore.getWppContactName(uj).takeIf { it.isNotBlank() && !it.contains("@") }
        }.getOrNull()
        return resolved ?: rawJid.substringBefore("@")
    }

    private fun isMsgStore(path: String?): Boolean {
        if (path.isNullOrBlank()) return false
        return path.endsWith("/msgstore.db") || path.endsWith("msgstore.db")
    }

    private inline fun runGuarded(block: () -> Unit) {
        if (inDbHook.get() == true) return
        inDbHook.set(true)
        try {
            block()
        } catch (t: Throwable) {
            logDebug("GhostRoom hook error", t)
        } finally {
            inDbHook.set(false)
        }
    }

    override fun getPluginName(): String = "Ghost Room"
}
