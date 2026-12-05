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
import android.os.SystemClock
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
import java.util.Collections

class JumpscaryRandom(loader: ClassLoader, preferences: SharedPreferences) :
    Feature(loader, preferences) {

    companion object {
        private const val PREF_ENABLED = "jumpscary_random_enabled"
        private const val PREF_IMAGES = "jumpscary_selected_images"
        private const val PREF_SOUNDS = "jumpscary_selected_sounds"
        private const val PREF_FREQ = "jumpscary_frequency"
        private const val PREF_CUSTOM_MIN = "jumpscary_custom_minutes"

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
    @Volatile private var inForeground = false
    @Volatile private var showing = false
    @Volatile private var nextFireAtMs = 0L

    private val imageBag = ArrayList<String>()
    private val soundBag = ArrayList<String>()
    private var lastImageId: String? = null
    private var lastSoundId: String? = null

    private val bgPauseRunnable = Runnable {
        inForeground = false
        handler.removeCallbacks(triggerRunnable)
    }

    private val triggerRunnable = Runnable {
        if (!inForeground) return@Runnable
        val activity = resumedRef?.get() ?: WppCore.getCurrentActivity()
        if (activity == null || activity.isFinishing || activity.isDestroyed) {
            scheduleWithDelay(2000L)
            return@Runnable
        }
        fireJumpscare(activity)
        val delay = nextDelayMs()
        nextFireAtMs = SystemClock.elapsedRealtime() + delay
        scheduleWithDelay(delay)
    }

    override fun getPluginName(): String = "JumpscaryRandom"

    override fun doHook() {
        if (!xprefs.getBoolean(PREF_ENABLED, false)) return

        WppCore.addListenerActivity { activity, state ->
            when (state) {
                WppCore.ActivityChangeState.ChangeType.RESUMED -> {
                    handler.removeCallbacks(bgPauseRunnable)
                    resumedRef = WeakReference(activity)
                    val wasBg = !inForeground
                    inForeground = true
                    val now = SystemClock.elapsedRealtime()
                    if (nextFireAtMs <= 0L) {
                        val firstDelay = nextDelayMs()
                        nextFireAtMs = now + firstDelay
                        scheduleWithDelay(firstDelay)
                    } else if (wasBg) {
                        val remaining = (nextFireAtMs - now).coerceAtLeast(1500L)
                        scheduleWithDelay(remaining)
                    }
                }
                WppCore.ActivityChangeState.ChangeType.PAUSED -> {
                    if (resumedRef?.get() === activity) {
                        // Sohbet degistirirken sayaci sifirlama; sadece gercekten arka plana gecerse durdur
                        handler.removeCallbacks(bgPauseRunnable)
                        handler.postDelayed(bgPauseRunnable, 1500L)
                    }
                }
                else -> {}
            }
        }
    }

    private fun nextDelayMs(): Long {
        return when (xprefs.getString(PREF_FREQ, "relaxed")) {
            "rare", "relaxed" -> (360 + rng.nextInt(361)) * 1000L         // Rahat: 6 - 12 dk
            "normal", "frequent" -> (165 + rng.nextInt(31)) * 1000L       // Sik: ~3 dk (2:45 - 3:15)
            "extreme" -> (55 + rng.nextInt(11)) * 1000L                   // Extreme: ~1 dk (55 - 65 sn)
            "chaos", "extreme_plus" -> (14 + rng.nextInt(3)) * 1000L      // Extreme+++: ~15 sn (14 - 16 sn)
            "custom" -> {
                val mins = xprefs.getInt(PREF_CUSTOM_MIN, 5).coerceIn(1, 60)
                mins * 60_000L
            }
            else -> (360 + rng.nextInt(361)) * 1000L
        }
    }

    private fun scheduleWithDelay(delayMs: Long) {
        handler.removeCallbacks(triggerRunnable)
        handler.postDelayed(triggerRunnable, delayMs)
    }

    private fun parseIds(key: String, map: Map<String, String>): List<String> {
        val raw = xprefs.getString(key, "1,2,3,4").orEmpty()
        val picked = raw.split(",").map { it.trim() }.filter { map.containsKey(it) }
        return if (picked.isEmpty()) map.keys.toList() else picked
    }

    private fun drawWithoutRepeat(
        pool: List<String>,
        bag: ArrayList<String>,
        lastId: String?
    ): String {
        if (pool.size == 1) return pool[0]
        bag.retainAll(pool.toSet())
        if (bag.isEmpty()) {
            bag.addAll(pool)
            Collections.shuffle(bag, rng)
            if (lastId != null && bag.size > 1 && bag[0] == lastId) {
                val swapIdx = 1 + rng.nextInt(bag.size - 1)
                Collections.swap(bag, 0, swapIdx)
            }
        }
        return bag.removeAt(0)
    }

    private fun fireJumpscare(activity: Activity) {
        if (showing) return
        val decor = activity.window?.decorView as? ViewGroup ?: return
        val modCtx = runCatching { FeatureLoader.moduleContext }.getOrNull() ?: return

        val imgIds = parseIds(PREF_IMAGES, IMAGE_MAP)
        val sndIds = parseIds(PREF_SOUNDS, SOUND_MAP)
        val imgId = drawWithoutRepeat(imgIds, imageBag, lastImageId)
        val sndId = drawWithoutRepeat(sndIds, soundBag, lastSoundId)
        lastImageId = imgId
        lastSoundId = sndId

        val imgPath = IMAGE_MAP[imgId] ?: return
        val sndPath = SOUND_MAP[sndId] ?: return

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
