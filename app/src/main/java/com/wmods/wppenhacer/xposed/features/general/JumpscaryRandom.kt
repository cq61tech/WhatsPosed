package com.wmods.wppenhacer.xposed.features.general

import android.app.Activity
import android.content.SharedPreferences
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.ViewGroup
import android.view.animation.OvershootInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import com.wmods.wppenhacer.xposed.core.Feature
import com.wmods.wppenhacer.xposed.core.FeatureLoader
import com.wmods.wppenhacer.xposed.core.WppCore
import java.io.File
import java.io.FileOutputStream
import java.lang.ref.WeakReference
import java.security.SecureRandom

class JumpscaryRandom(loader: ClassLoader, preferences: SharedPreferences) :
    Feature(loader, preferences) {

    companion object {
        private const val PREF_ENABLED = "jumpscary_random_enabled"
        private const val PREF_IMAGES = "jumpscary_selected_images"
        private const val PREF_SOUNDS = "jumpscary_selected_sounds"
        private const val PREF_FREQ = "jumpscary_frequency"

        private val IMAGE_MAP = mapOf(
            "1" to "jumpscary/images/jumpscare_1.png",
            "2" to "jumpscary/images/jumpscare_2.png",
            "3" to "jumpscary/images/jumpscare_3.jpg",
            "4" to "jumpscary/images/jumpscare_4.png",
        )
        private val SOUND_MAP = mapOf(
            "1" to "jumpscary/sounds/jumpsound_1.mp3",
            "2" to "jumpscary/sounds/jumpsound_2.mp3",
            "3" to "jumpscary/sounds/jumpsound_3.mp3",
            "4" to "jumpscary/sounds/jumpsound_4.m4a",
        )
    }

    private val handler = Handler(Looper.getMainLooper())
    private val rng = SecureRandom()
    @Volatile private var resumedRef: WeakReference<Activity>? = null
    @Volatile private var scheduled = false
    @Volatile private var showing = false

    private val triggerRunnable = Runnable {
        scheduled = false
        val activity = resumedRef?.get()
        if (activity == null || activity.isFinishing || activity.isDestroyed || !activity.hasWindowFocus()) {
            scheduleNext()
            return@Runnable
        }
        fireJumpscare(activity)
        scheduleNext()
    }

    override fun getPluginName(): String = "JumpscaryRandom"

    override fun doHook() {
        if (!xprefs.getBoolean(PREF_ENABLED, false)) return

        WppCore.addListenerActivity { activity, state ->
            when (state) {
                WppCore.ActivityChangeState.ChangeType.RESUMED -> {
                    resumedRef = WeakReference(activity)
                    if (!scheduled) scheduleNext()
                }
                WppCore.ActivityChangeState.ChangeType.PAUSED -> {
                    if (resumedRef?.get() === activity) {
                        resumedRef = null
                        cancelScheduled()
                    }
                }
                else -> {}
            }
        }
    }

    private fun nextDelayMs(): Long {
        val (minSec, maxSec) = when (xprefs.getString(PREF_FREQ, "normal")) {
            "rare" -> 480 to 1200
            "frequent" -> 45 to 150
            "chaos" -> 15 to 45
            else -> 180 to 480
        }
        val span = (maxSec - minSec).coerceAtLeast(1)
        return (minSec + rng.nextInt(span + 1)) * 1000L
    }

    private fun scheduleNext() {
        if (scheduled || resumedRef?.get() == null) return
        scheduled = true
        handler.postDelayed(triggerRunnable, nextDelayMs())
    }

    private fun cancelScheduled() {
        scheduled = false
        handler.removeCallbacks(triggerRunnable)
    }

    private fun parseIds(key: String, map: Map<String, String>): List<String> {
        val raw = xprefs.getString(key, "1,2,3,4").orEmpty()
        val picked = raw.split(",").map { it.trim() }.filter { map.containsKey(it) }
        return if (picked.isEmpty()) map.keys.toList() else picked
    }

    private fun fireJumpscare(activity: Activity) {
        if (showing) return
        val decor = activity.window?.decorView as? ViewGroup ?: return
        val modCtx = runCatching { FeatureLoader.moduleContext }.getOrNull() ?: return

        val imgIds = parseIds(PREF_IMAGES, IMAGE_MAP)
        val sndIds = parseIds(PREF_SOUNDS, SOUND_MAP)
        val imgPath = IMAGE_MAP[imgIds[rng.nextInt(imgIds.size)]] ?: return
        val sndPath = SOUND_MAP[sndIds[rng.nextInt(sndIds.size)]] ?: return

        val dm = activity.resources.displayMetrics
        val bmp = decodeScaledBitmap(modCtx, imgPath, dm.widthPixels) ?: return

        showing = true
        val overlay = FrameLayout(activity).apply {
            setBackgroundColor(Color.argb(185, 0, 0, 0))
            elevation = 999f
            isClickable = true
            isFocusable = false
        }

        val iv = ImageView(activity).apply {
            setImageBitmap(bmp)
            scaleType = ImageView.ScaleType.FIT_CENTER
            scaleX = 0.05f
            scaleY = 0.05f
            alpha = 0f
            layoutParams = FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER
            )
        }
        overlay.addView(iv)

        var removed = false
        fun cleanup() {
            if (removed) return
            removed = true
            showing = false
            runCatching { decor.removeView(overlay) }
            runCatching {
                iv.setImageDrawable(null)
                if (!bmp.isRecycled) bmp.recycle()
            }
        }

        overlay.setOnClickListener { cleanup() }
        decor.addView(overlay, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        playAssetSound(activity, modCtx, sndPath)

        iv.animate()
            .scaleX(1.14f)
            .scaleY(1.14f)
            .alpha(1f)
            .setDuration(165L)
            .setInterpolator(OvershootInterpolator(1.45f))
            .withEndAction {
                iv.animate()
                    .scaleX(1.04f)
                    .scaleY(1.04f)
                    .setDuration(110L)
                    .withEndAction {
                        handler.postDelayed({
                            if (removed) return@postDelayed
                            overlay.animate().alpha(0f).setDuration(180L).withEndAction { cleanup() }.start()
                        }, 680L)
                    }
                    .start()
            }
            .start()
    }

    private fun decodeScaledBitmap(modCtx: android.content.Context, assetPath: String, maxW: Int): Bitmap? {
        return runCatching {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            modCtx.assets.open(assetPath).use { BitmapFactory.decodeStream(it, null, opts) }
            var sample = 1
            val targetW = maxW.coerceAtMost(1080)
            while (opts.outWidth / sample > targetW * 2) sample *= 2
            val dec = BitmapFactory.Options().apply { inSampleSize = sample }
            modCtx.assets.open(assetPath).use { BitmapFactory.decodeStream(it, null, dec) }
        }.onFailure { logDebug(it) }.getOrNull()
    }

    private fun playAssetSound(activity: Activity, modCtx: android.content.Context, assetPath: String) {
        runCatching {
            val mp = MediaPlayer()
            mp.setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            val loaded = runCatching {
                val afd = modCtx.assets.openFd(assetPath)
                mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
                afd.close()
                true
            }.getOrDefault(false)

            if (!loaded) {
                val ext = assetPath.substringAfterLast('.', "mp3")
                val tmp = File(activity.cacheDir, "wp_js_${assetPath.hashCode()}.$ext")
                if (!tmp.exists() || tmp.length() == 0L) {
                    modCtx.assets.open(assetPath).use { input ->
                        FileOutputStream(tmp).use { output -> input.copyTo(output) }
                    }
                }
                mp.setDataSource(tmp.absolutePath)
            }
            mp.setOnCompletionListener { runCatching { it.release() } }
            mp.setOnErrorListener { player, _, _ ->
                runCatching { player.release() }
                true
            }
            mp.prepare()
            mp.start()
        }.onFailure { logDebug(it) }
    }
}
