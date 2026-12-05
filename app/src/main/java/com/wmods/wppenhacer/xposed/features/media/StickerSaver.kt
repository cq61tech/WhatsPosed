package com.wmods.wppenhacer.xposed.features.media

import android.app.Dialog
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.drawable.Drawable
import android.os.Handler
import android.os.Looper
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import com.highcapable.kavaref.KavaRef.Companion.resolve
import com.highcapable.yukihookapi.extension.kavaref.hookAll
import com.wmods.wppenhacer.R
import com.wmods.wppenhacer.xposed.core.Feature
import com.wmods.wppenhacer.xposed.core.WppCore
import com.wmods.wppenhacer.xposed.core.components.FMessageWpp
import com.wmods.wppenhacer.xposed.features.providers.ContextMenuActionProvider
import com.wmods.wppenhacer.xposed.utils.Utils
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.concurrent.CompletableFuture

class StickerSaver(classLoader: ClassLoader, preferences: SharedPreferences) :
    Feature(classLoader, preferences) {

    companion object {
        private const val MEDIA_TYPE_STICKER = 20
        private const val TAG_SAVE_STICKER_BTN = "wp_save_sticker_sheet_btn"
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    override fun doHook() {
        if (!xprefs.getBoolean("download_sticker", false)) return

        registerLongPressAction()
        hookStickerInfoBottomSheet()
    }

    private fun isStickerMessage(fMessage: FMessageWpp): Boolean {
        val mt = fMessage.mediaType
        if (mt == MEDIA_TYPE_STICKER || mt == 105) return true
        val file = runCatching { fMessage.mediaFile }.getOrNull()
        if (file != null) {
            val ext = file.extension.lowercase()
            val path = file.absolutePath.lowercase()
            if (ext == "webp" || path.contains("sticker")) return true
        }
        val obj = runCatching {
            FMessageWpp::class.java.getDeclaredField("fmessage").apply { isAccessible = true }.get(fMessage)
        }.getOrNull() ?: return false
        val clsName = obj.javaClass.name.lowercase()
        if (clsName.contains("sticker")) return true
        // Alan taramasi (yeni WA surumlerinde sticker MIME / webp izi)
        var c: Class<*>? = obj.javaClass
        var depth = 0
        while (c != null && depth < 3) {
            for (f in c.declaredFields) {
                if (f.type == String::class.java) {
                    runCatching {
                        f.isAccessible = true
                        val s = (f.get(obj) as? String)?.lowercase().orEmpty()
                        if (s == "image/webp" || s.contains("sticker")) return true
                    }
                }
            }
            c = c.superclass
            depth++
        }
        return false
    }

    private fun registerLongPressAction() {
        ContextMenuActionProvider.register { _, _, fMessage ->
            if (!isStickerMessage(fMessage)) return@register null
            ContextMenuActionProvider.ContextMenuAction(
                title = Utils.getString(R.string.save_sticker_action),
                icon = R.drawable.download
            ) {
                CompletableFuture.runAsync { saveStickerFromMessage(fMessage) }
            }
        }
    }

    private fun hookStickerInfoBottomSheet() {
        runCatching {
            Dialog::class.java.resolve().method {
                name = "show"
            }.hookAll {
                after {
                    val dialog = instance as? Dialog ?: return@after
                    val decor = dialog.window?.decorView as? ViewGroup ?: return@after
                    decor.post { runCatching { tryInjectSheetButton(dialog, decor) } }
                    decor.postDelayed({
                        runCatching {
                            if (dialog.isShowing) tryInjectSheetButton(dialog, decor)
                        }
                    }, 120L)
                }
            }
        }.onFailure { logDebug(it) }
    }

    private fun tryInjectSheetButton(dialog: Dialog, decor: ViewGroup) {
        if (decor.findViewWithTag<View>(TAG_SAVE_STICKER_BTN) != null) return

        val sheet = (findViewByResName(decor, "design_bottom_sheet") as? ViewGroup) ?: decor
        val stickerImg = findStickerPreviewImage(sheet) ?: return
        val (actionContainer, templateRow) = findSheetActionListAndRow(sheet) ?: return

        val refText = findFirstTextView(templateRow ?: actionContainer)
        val refIcon = findFirstImageView(templateRow ?: actionContainer)
        val ctx = actionContainer.context

        val row = LinearLayout(ctx).apply {
            tag = TAG_SAVE_STICKER_BTN
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            val padStart = templateRow?.paddingStart?.takeIf { it > 0 } ?: Utils.dipToPixels(20)
            val padEnd = templateRow?.paddingEnd?.takeIf { it > 0 } ?: Utils.dipToPixels(20)
            val padTop = templateRow?.paddingTop?.takeIf { it > 0 } ?: Utils.dipToPixels(14)
            val padBot = templateRow?.paddingBottom?.takeIf { it > 0 } ?: Utils.dipToPixels(14)
            setPadding(padStart, padTop, padEnd, padBot)
            minimumHeight = templateRow?.height?.takeIf { it >= Utils.dipToPixels(44) } ?: Utils.dipToPixels(52)
            val outValue = TypedValue()
            if (ctx.theme.resolveAttribute(android.R.attr.selectableItemBackground, outValue, true)) {
                setBackgroundResource(outValue.resourceId)
            }
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }

        val iconSize = Utils.dipToPixels(24)
        val iconView = ImageView(ctx).apply {
            runCatching { setImageResource(R.drawable.download) }
            val tintColor = refIcon?.imageTintList?.defaultColor ?: refText?.currentTextColor
            if (tintColor != null) {
                imageTintList = android.content.res.ColorStateList.valueOf(tintColor)
            }
            layoutParams = LinearLayout.LayoutParams(iconSize, iconSize).apply {
                marginEnd = Utils.dipToPixels(24)
            }
        }

        val labelView = TextView(ctx).apply {
            text = Utils.getString(R.string.save_sticker_action)
            gravity = Gravity.CENTER_VERTICAL
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15.5f)
            if (refText != null) {
                setTextColor(refText.currentTextColor)
                typeface = refText.typeface
                setTextSize(TypedValue.COMPLEX_UNIT_PX, refText.textSize)
            }
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }

        row.addView(iconView)
        row.addView(labelView)
        row.setOnClickListener {
            val drawable = stickerImg.drawable
            if (drawable == null) {
                Utils.showToast(Utils.getString(R.string.save_sticker_failed), Toast.LENGTH_SHORT)
                return@setOnClickListener
            }
            val bmp = drawableToBitmap(drawable)
            dialog.dismiss()
            if (bmp == null) {
                Utils.showToast(Utils.getString(R.string.save_sticker_failed), Toast.LENGTH_SHORT)
                return@setOnClickListener
            }
            val currentJid = WppCore.getCurrentUserJid()
            CompletableFuture.runAsync { saveBitmapAsPng(bmp, currentJid) }
        }
        actionContainer.addView(row)
    }

    private fun findSheetActionListAndRow(sheet: ViewGroup): Pair<LinearLayout, View?>? {
        // 1) "Favoriler'e ekle" / "Duzenle" / "Cikartma paketine ekle" metninden dis dikey listeye cik
        val queue = ArrayDeque<View>()
        queue.add(sheet)
        var anchorText: TextView? = null
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            if (cur is TextView) {
                val t = cur.text?.toString()?.lowercase().orEmpty()
                if (t.contains("favori") || t.contains("favorite") ||
                    t.contains("paket") || t.contains("pack") ||
                    t == "düzenle" || t == "edit"
                ) {
                    anchorText = cur
                    break
                }
            }
            if (cur is ViewGroup) {
                for (i in 0 until cur.childCount) queue.add(cur.getChildAt(i))
            }
        }

        if (anchorText != null) {
            var rowCandidate: View = anchorText
            var parent = rowCandidate.parent as? ViewGroup
            while (parent != null && parent !== sheet) {
                if (parent is LinearLayout &&
                    parent.orientation == LinearLayout.VERTICAL &&
                    parent.childCount >= 2 &&
                    countTextRows(parent) >= 2
                ) {
                    return parent to rowCandidate
                }
                rowCandidate = parent
                parent = parent.parent as? ViewGroup
            }
        }

        // 2) Fallback: en cok tiklanabilir menu satirina sahip dikey LinearLayout
        val fallback = findSheetActionContainer(sheet) ?: return null
        val sampleRow = (0 until fallback.childCount).map { fallback.getChildAt(it) }
            .firstOrNull { it.visibility == View.VISIBLE && it is ViewGroup }
        return fallback to sampleRow
    }

    private fun countTextRows(vg: ViewGroup): Int {
        var count = 0
        for (i in 0 until vg.childCount) {
            val c = vg.getChildAt(i)
            if (c.visibility == View.VISIBLE && findFirstTextView(c) != null) count++
        }
        return count
    }

    private fun findFirstImageView(v: View): ImageView? {
        if (v is ImageView && v.drawable != null) return v
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) {
                findFirstImageView(v.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    private fun findStickerPreviewImage(root: ViewGroup): ImageView? {
        val candidateNames = arrayOf(
            "sticker_view",
            "sticker_image",
            "sticker_preview",
            "sticker_info_image",
            "sticker"
        )
        for (name in candidateNames) {
            val v = findViewByResName(root, name) as? ImageView
            if (v != null && v.drawable != null) return v
        }
        // Fallback: check if this sheet explicitly mentions sticker info controls
        val hasStickerMarker = findViewByResName(root, "sticker_info_container") != null ||
            findViewByResName(root, "sticker_info_title") != null ||
            findViewByResName(root, "add_to_favorites_button") != null ||
            findViewByResName(root, "view_more_stickers_button") != null ||
            containsStickerSheetText(root)
        if (!hasStickerMarker) return null

        val queue = ArrayDeque<View>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            if (cur is ImageView && cur.drawable != null && cur.width >= Utils.dipToPixels(64)) {
                return cur
            }
            if (cur is ViewGroup) {
                for (i in 0 until cur.childCount) queue.add(cur.getChildAt(i))
            }
        }
        return null
    }

    private fun findSheetActionContainer(sheet: ViewGroup): LinearLayout? {
        val favNames = arrayOf(
            "add_to_favorites_button",
            "remove_from_favorites_button",
            "view_more_stickers_button",
            "sticker_info_actions",
            "sticker_info_buttons"
        )
        for (name in favNames) {
            val v = findViewByResName(sheet, name)
            if (v is LinearLayout && v.orientation == LinearLayout.VERTICAL) return v
            val p = v?.parent as? LinearLayout
            if (p != null && p.orientation == LinearLayout.VERTICAL) return p
        }
        val queue = ArrayDeque<View>()
        queue.add(sheet)
        var best: LinearLayout? = null
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            if (cur is LinearLayout && cur.orientation == LinearLayout.VERTICAL && cur.childCount >= 2) {
                best = cur
            }
            if (cur is ViewGroup) {
                for (i in 0 until cur.childCount) queue.add(cur.getChildAt(i))
            }
        }
        return best
    }

    private fun findViewByResName(root: ViewGroup, resName: String): View? {
        val id = Utils.getID(resName, "id")
        if (id > 0) {
            root.findViewById<View>(id)?.let { return it }
        }
        val queue = ArrayDeque<View>()
        queue.add(root)
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            if (cur.id != View.NO_ID) {
                val entry = runCatching { cur.resources.getResourceEntryName(cur.id) }.getOrNull()
                if (entry == resName) return cur
            }
            if (cur is ViewGroup) {
                for (i in 0 until cur.childCount) queue.add(cur.getChildAt(i))
            }
        }
        return null
    }

    private fun containsStickerSheetText(root: ViewGroup): Boolean {
        val queue = ArrayDeque<View>()
        queue.add(root)
        var hits = 0
        while (queue.isNotEmpty()) {
            val cur = queue.removeFirst()
            if (cur is TextView) {
                val t = cur.text?.toString()?.lowercase().orEmpty()
                if (t.contains("favori") || t.contains("favorite") ||
                    t.contains("çıkartma") || t.contains("sticker") ||
                    t.contains("paketi") || t.contains("pack")
                ) {
                    hits++
                    if (hits >= 1) return true
                }
            }
            if (cur is ViewGroup) {
                for (i in 0 until cur.childCount) queue.add(cur.getChildAt(i))
            }
        }
        return false
    }

    private fun findFirstTextView(root: View): TextView? {
        if (root is TextView && root.text.isNotEmpty()) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                findFirstTextView(root.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    private fun saveStickerFromMessage(fMessage: FMessageWpp) {
        val srcFile = fMessage.mediaFile
        if (srcFile == null || !srcFile.exists()) {
            showToastMain(Utils.getString(R.string.save_sticker_failed))
            return
        }
        val dest = Utils.getDestination("Stickers")
        val bytes = runCatching { srcFile.readBytes() }.getOrNull()
        if (bytes == null || bytes.isEmpty()) {
            showToastMain(Utils.getString(R.string.save_sticker_failed))
            return
        }

        val animated = isAnimatedWebp(bytes)
        if (animated) {
            val name = buildFileName(fMessage.key.remoteJid, "webp")
            var savedTo = dest
            val err = Utils.copyFile(srcFile, dest, name) { savedTo = it }
            notifySaveResult(err, savedTo, isAnimated = true)
            return
        }

        val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        if (bmp != null) {
            saveBitmapAsPng(bmp, fMessage.key.remoteJid)
        } else {
            val ext = srcFile.extension.ifBlank { "webp" }
            val name = buildFileName(fMessage.key.remoteJid, ext)
            var savedTo = dest
            val err = Utils.copyFile(srcFile, dest, name) { savedTo = it }
            notifySaveResult(err, savedTo, isAnimated = false)
        }
    }

    private fun saveBitmapAsPng(bmp: Bitmap, userJid: FMessageWpp.UserJid?) {
        try {
            val baos = ByteArrayOutputStream()
            bmp.compress(Bitmap.CompressFormat.PNG, 100, baos)
            val pngBytes = baos.toByteArray()
            val dest = Utils.getDestination("Stickers")
            val name = buildFileName(userJid, "png")
            var savedTo = dest
            val err = Utils.copyFile(ByteArrayInputStream(pngBytes), dest, name) { savedTo = it }
            notifySaveResult(err, savedTo, isAnimated = false)
        } catch (e: Exception) {
            logDebug(e)
            showToastMain(Utils.getString(R.string.save_sticker_failed))
        } finally {
            if (!bmp.isRecycled) bmp.recycle()
        }
    }

    private fun buildFileName(userJid: FMessageWpp.UserJid?, ext: String): String {
        return if (userJid != null && !userJid.isNull) {
            runCatching { Utils.generateName(userJid, ext) }.getOrElse {
                "sticker_${System.currentTimeMillis()}.$ext"
            }
        } else {
            "sticker_${System.currentTimeMillis()}.$ext"
        }
    }

    private fun notifySaveResult(error: String?, savedTo: String, isAnimated: Boolean) {
        if (error.isNullOrEmpty()) {
            val msg = if (isAnimated) {
                Utils.getString(R.string.save_sticker_saved_webp)
            } else {
                Utils.getString(R.string.save_sticker_saved_png)
            }
            showToastMain("$msg\n$savedTo")
        } else {
            showToastMain("${Utils.getString(R.string.save_sticker_failed)}: $error")
        }
    }

    private fun showToastMain(msg: String) {
        mainHandler.post { Utils.showToast(msg, Toast.LENGTH_SHORT) }
    }

    private fun drawableToBitmap(drawable: Drawable): Bitmap? {
        val w = drawable.intrinsicWidth.takeIf { it > 0 } ?: 512
        val h = drawable.intrinsicHeight.takeIf { it > 0 } ?: 512
        return runCatching {
            val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            val oldBounds = drawable.copyBounds()
            drawable.setBounds(0, 0, w, h)
            drawable.draw(canvas)
            drawable.bounds = oldBounds
            bmp
        }.getOrNull()
    }

    private fun isAnimatedWebp(bytes: ByteArray): Boolean {
        if (bytes.size < 32) return false
        val isWebp = bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
            bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
            bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() &&
            bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte()
        if (!isWebp) return false
        val limit = minOf(bytes.size - 4, 256)
        for (i in 12..limit) {
            if (bytes[i] == 'A'.code.toByte() && bytes[i + 1] == 'N'.code.toByte() &&
                bytes[i + 2] == 'I'.code.toByte() && bytes[i + 3] == 'M'.code.toByte()
            ) return true
        }
        return false
    }

    override fun getPluginName(): String = "Sticker Saver"
}
