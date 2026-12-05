package com.wmods.wppenhacer.ui.compose

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.AudioAttributes
import android.media.MediaPlayer
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.preference.PreferenceManager
import com.wmods.wppenhacer.R
import kotlinx.coroutines.delay
import java.io.File
import java.io.FileOutputStream

object JumpscaryCatalog {
    data class ImageItem(val id: String, val assetPath: String)
    data class SoundItem(val id: String, val label: String, val assetPath: String)

    val images = listOf(
        ImageItem("1", "jumpscary/images/jumpscare_1.png"),
        ImageItem("2", "jumpscary/images/jumpscare_2.png"),
        ImageItem("3", "jumpscary/images/jumpscare_3.jpg"),
        ImageItem("4", "jumpscary/images/jumpscare_4.png"),
    )

    val sounds = listOf(
        SoundItem("1", "Jump Sound 1", "jumpscary/sounds/jumpsound_1.mp3"),
        SoundItem("2", "Jump Sound 2", "jumpscary/sounds/jumpsound_2.mp3"),
        SoundItem("3", "Jump Sound 3", "jumpscary/sounds/jumpsound_3.mp3"),
        SoundItem("4", "Jump Sound 4", "jumpscary/sounds/jumpsound_4.m4a"),
    )

    const val PREF_ENABLED = "jumpscary_random_enabled"
    const val PREF_IMAGES = "jumpscary_selected_images"
    const val PREF_SOUNDS = "jumpscary_selected_sounds"
    const val PREF_FREQ = "jumpscary_frequency"
    const val PREF_CUSTOM_MIN = "jumpscary_custom_minutes"
}

class JumpscaryRandomPrefs(context: Context) {
    private val sp = PreferenceManager.getDefaultSharedPreferences(context)

    var enabled by mutableStateOf(sp.getBoolean(JumpscaryCatalog.PREF_ENABLED, false))
        private set
    var selectedImages by mutableStateOf(parseCsv(sp.getString(JumpscaryCatalog.PREF_IMAGES, "1,2,3,4")))
        private set
    var selectedSounds by mutableStateOf(parseCsv(sp.getString(JumpscaryCatalog.PREF_SOUNDS, "1,2,3,4")))
        private set
    var frequency by mutableStateOf(normalizeFreq(sp.getString(JumpscaryCatalog.PREF_FREQ, "relaxed")))
        private set
    var customMinutes by mutableIntStateOf(sp.getInt(JumpscaryCatalog.PREF_CUSTOM_MIN, 5).coerceIn(1, 60))
        private set

    fun updateEnabled(v: Boolean) {
        enabled = v
        sp.edit().putBoolean(JumpscaryCatalog.PREF_ENABLED, v).apply()
    }

    fun toggleImage(id: String) {
        val next = selectedImages.toMutableSet()
        if (next.contains(id)) {
            if (next.size > 1) next.remove(id)
        } else {
            next.add(id)
        }
        selectedImages = next
        sp.edit().putString(JumpscaryCatalog.PREF_IMAGES, next.sorted().joinToString(",")).apply()
    }

    fun toggleSound(id: String) {
        val next = selectedSounds.toMutableSet()
        if (next.contains(id)) {
            if (next.size > 1) next.remove(id)
        } else {
            next.add(id)
        }
        selectedSounds = next
        sp.edit().putString(JumpscaryCatalog.PREF_SOUNDS, next.sorted().joinToString(",")).apply()
    }

    fun updateFrequency(freq: String) {
        frequency = freq
        sp.edit().putString(JumpscaryCatalog.PREF_FREQ, freq).apply()
    }

    fun updateCustomMinutes(mins: Int) {
        val clamped = mins.coerceIn(1, 60)
        customMinutes = clamped
        sp.edit().putInt(JumpscaryCatalog.PREF_CUSTOM_MIN, clamped).apply()
    }

    private fun normalizeFreq(raw: String?): String = when (raw) {
        "rare", "relaxed" -> "relaxed"
        "normal", "frequent" -> "frequent"
        "extreme" -> "extreme"
        "chaos", "extreme_plus" -> "extreme_plus"
        "custom" -> "custom"
        else -> "relaxed"
    }

    private fun parseCsv(raw: String?): Set<String> {
        val set = raw.orEmpty().split(",").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
        return if (set.isEmpty()) setOf("1", "2", "3", "4") else set
    }
}

private fun decodeScaledAssetBitmap(context: Context, assetPath: String, reqWidth: Int): Bitmap? {
    return runCatching {
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.assets.open(assetPath).use { BitmapFactory.decodeStream(it, null, opts) }
        var sample = 1
        while (opts.outWidth / sample > reqWidth * 2) sample *= 2
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sample }
        context.assets.open(assetPath).use { BitmapFactory.decodeStream(it, null, decodeOpts) }
    }.getOrNull()
}

private fun playAssetSound(context: Context, assetPath: String, holder: MutableList<MediaPlayer?>) {
    holder.firstOrNull()?.let {
        runCatching { it.stop() }
        runCatching { it.release() }
    }
    holder.clear()

    val mp = MediaPlayer()
    try {
        mp.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
        )
        val loaded = runCatching {
            val afd = context.assets.openFd(assetPath)
            mp.setDataSource(afd.fileDescriptor, afd.startOffset, afd.length)
            afd.close()
            true
        }.getOrDefault(false)

        if (!loaded) {
            val ext = assetPath.substringAfterLast('.', "mp3")
            val tmp = File(context.cacheDir, "wp_js_preview_${assetPath.hashCode()}.$ext")
            context.assets.open(assetPath).use { input ->
                FileOutputStream(tmp).use { output -> input.copyTo(output) }
            }
            mp.setDataSource(tmp.absolutePath)
        }
        mp.setOnCompletionListener {
            runCatching { it.release() }
            holder.remove(it)
        }
        mp.setOnErrorListener { player, _, _ ->
            runCatching { player.release() }
            holder.remove(player)
            true
        }
        mp.prepare()
        mp.start()
        holder.add(mp)
    } catch (_: Throwable) {
        runCatching { mp.release() }
    }
}

@Composable
fun JumpscaryRandomScreen(prefs: JumpscaryRandomPrefs, onBack: () -> Unit) {
    val context = LocalContext.current
    val scroll = rememberScrollState()
    val cs = MaterialTheme.colorScheme
    val playerHolder = remember { mutableListOf<MediaPlayer?>() }
    var playingSoundId by remember { mutableStateOf<String?>(null) }
    var testImagePath by remember { mutableStateOf<String?>(null) }
    var lastTestImgId by remember { mutableStateOf<String?>(null) }
    var lastTestSndId by remember { mutableStateOf<String?>(null) }

    val bitmaps = remember(context) {
        JumpscaryCatalog.images.associate { item ->
            item.id to decodeScaledAssetBitmap(context, item.assetPath, 420)
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            playerHolder.forEach {
                runCatching { it?.stop() }
                runCatching { it?.release() }
            }
            playerHolder.clear()
        }
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(cs.background)
                .statusBarsPadding()
                .navigationBarsPadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Canvas(modifier = Modifier.size(22.dp)) {
                        val c = cs.onBackground
                        val sw = 2.3.dp.toPx()
                        val midY = size.height * 0.5f
                        drawLine(c, Offset(size.width * 0.84f, midY), Offset(size.width * 0.20f, midY), sw, StrokeCap.Round)
                        drawLine(c, Offset(size.width * 0.46f, size.height * 0.22f), Offset(size.width * 0.18f, midY), sw, StrokeCap.Round)
                        drawLine(c, Offset(size.width * 0.46f, size.height * 0.78f), Offset(size.width * 0.18f, midY), sw, StrokeCap.Round)
                    }
                }
                Text(
                    text = stringResource(R.string.jumpscary_random_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onBackground,
                    modifier = Modifier.weight(1f).padding(start = 4.dp)
                )
            }

            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(scroll)
                    .padding(horizontal = 16.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)
            ) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = cs.surfaceContainerHigh,
                    border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.5f))
                ) {
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = stringResource(R.string.jumpscary_random_enable),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = cs.onSurface,
                                modifier = Modifier.weight(1f)
                            )
                            Switch(checked = prefs.enabled, onCheckedChange = { prefs.updateEnabled(it) })
                        }

                        // 5 sade mod (aciklama yok, surprizli butonlar)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(
                                "relaxed" to R.string.jumpscary_freq_relaxed,
                                "frequent" to R.string.jumpscary_freq_frequent,
                                "extreme" to R.string.jumpscary_freq_extreme,
                            ).forEach { (key, resId) ->
                                FilterChip(
                                    selected = prefs.frequency == key,
                                    onClick = { prefs.updateFrequency(key) },
                                    label = { Text(stringResource(resId), fontSize = 12.5.sp) }
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            listOf(
                                "extreme_plus" to R.string.jumpscary_freq_extreme_plus,
                                "custom" to R.string.jumpscary_freq_custom,
                            ).forEach { (key, resId) ->
                                FilterChip(
                                    selected = prefs.frequency == key,
                                    onClick = { prefs.updateFrequency(key) },
                                    label = { Text(stringResource(resId), fontSize = 12.5.sp) }
                                )
                            }
                        }

                        if (prefs.frequency == "custom") {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = stringResource(R.string.jumpscary_custom_minutes_label, prefs.customMinutes),
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.Medium,
                                    color = cs.onSurface
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    OutlinedButton(
                                        onClick = { prefs.updateCustomMinutes(prefs.customMinutes - 1) },
                                        shape = RoundedCornerShape(12.dp)
                                    ) { Text("-") }
                                    OutlinedButton(
                                        onClick = { prefs.updateCustomMinutes(prefs.customMinutes + 1) },
                                        shape = RoundedCornerShape(12.dp)
                                    ) { Text("+") }
                                }
                            }
                        }

                        Button(
                            onClick = {
                                val imgPool = JumpscaryCatalog.images.filter { it.id in prefs.selectedImages }
                                    .ifEmpty { JumpscaryCatalog.images }
                                val sndPool = JumpscaryCatalog.sounds.filter { it.id in prefs.selectedSounds }
                                    .ifEmpty { JumpscaryCatalog.sounds }
                                val imgCandidates = if (imgPool.size > 1) imgPool.filter { it.id != lastTestImgId } else imgPool
                                val sndCandidates = if (sndPool.size > 1) sndPool.filter { it.id != lastTestSndId } else sndPool
                                val pickedImg = imgCandidates.random()
                                val pickedSnd = sndCandidates.random()
                                lastTestImgId = pickedImg.id
                                lastTestSndId = pickedSnd.id
                                testImagePath = pickedImg.assetPath
                                playAssetSound(context, pickedSnd.assetPath, playerHolder)
                            },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Text(stringResource(R.string.jumpscary_test_combo))
                        }
                    }
                }

                Text(
                    text = stringResource(R.string.jumpscary_images_header),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.primary,
                    modifier = Modifier.padding(start = 4.dp)
                )

                for (rowItems in JumpscaryCatalog.images.chunked(2)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        for (item in rowItems) {
                            val isSelected = item.id in prefs.selectedImages
                            val bmp = bitmaps[item.id]
                            Surface(
                                modifier = Modifier
                                    .weight(1f)
                                    .aspectRatio(0.72f)
                                    .clip(RoundedCornerShape(22.dp))
                                    .clickable { prefs.toggleImage(item.id) },
                                shape = RoundedCornerShape(22.dp),
                                border = BorderStroke(
                                    width = if (isSelected) 2.5.dp else 1.dp,
                                    color = if (isSelected) cs.primary else cs.outlineVariant.copy(alpha = 0.5f)
                                ),
                                color = cs.surfaceContainer
                            ) {
                                Box(modifier = Modifier.fillMaxSize()) {
                                    if (bmp != null) {
                                        Image(
                                            bitmap = bmp.asImageBitmap(),
                                            contentDescription = "Image ${item.id}",
                                            contentScale = ContentScale.Crop,
                                            modifier = Modifier.fillMaxSize()
                                        )
                                    }
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .height(50.dp)
                                            .align(Alignment.BottomCenter)
                                            .background(
                                                Brush.verticalGradient(
                                                    listOf(Color.Transparent, Color.Black.copy(alpha = 0.65f))
                                                )
                                            )
                                    )
                                    Text(
                                        text = "#${item.id}",
                                        color = Color.White,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier
                                            .align(Alignment.BottomStart)
                                            .padding(horizontal = 12.dp, vertical = 10.dp)
                                    )
                                    Box(
                                        modifier = Modifier
                                            .align(Alignment.TopEnd)
                                            .padding(10.dp)
                                            .size(24.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (isSelected) cs.primary else Color.Black.copy(alpha = 0.45f)
                                            ),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        if (isSelected) {
                                            Canvas(modifier = Modifier.size(12.dp)) {
                                                val p = Path().apply {
                                                    moveTo(size.width * 0.16f, size.height * 0.52f)
                                                    lineTo(size.width * 0.42f, size.height * 0.78f)
                                                    lineTo(size.width * 0.86f, size.height * 0.24f)
                                                }
                                                drawPath(p, Color.White, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                Text(
                    text = stringResource(R.string.jumpscary_sounds_header),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.primary,
                    modifier = Modifier.padding(start = 4.dp, top = 4.dp)
                )

                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = cs.surfaceContainerHigh,
                    border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.5f))
                ) {
                    Column(modifier = Modifier.fillMaxWidth()) {
                        JumpscaryCatalog.sounds.forEachIndexed { idx, sound ->
                            val checked = sound.id in prefs.selectedSounds
                            val isPlaying = playingSoundId == sound.id
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        playingSoundId = sound.id
                                        playAssetSound(context, sound.assetPath, playerHolder)
                                    }
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(34.dp)
                                        .clip(CircleShape)
                                        .background(
                                            if (isPlaying) cs.primary.copy(alpha = 0.22f)
                                            else cs.surfaceContainerHighest
                                        ),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Canvas(modifier = Modifier.size(14.dp)) {
                                        val triangle = Path().apply {
                                            moveTo(size.width * 0.22f, size.height * 0.14f)
                                            lineTo(size.width * 0.88f, size.height * 0.50f)
                                            lineTo(size.width * 0.22f, size.height * 0.86f)
                                            close()
                                        }
                                        drawPath(triangle, color = cs.primary)
                                    }
                                }
                                Text(
                                    text = sound.label,
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = FontWeight.Medium,
                                    color = cs.onSurface,
                                    modifier = Modifier.weight(1f).padding(start = 14.dp)
                                )
                                Checkbox(checked = checked, onCheckedChange = { prefs.toggleSound(sound.id) })
                            }
                            if (idx < JumpscaryCatalog.sounds.lastIndex) {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 16.dp)
                                        .height(1.dp)
                                        .background(cs.outlineVariant.copy(alpha = 0.35f))
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(20.dp))
            }
        }

        val activeTestPath = testImagePath
        if (activeTestPath != null) {
            val testBmp = remember(activeTestPath) { decodeScaledAssetBitmap(context, activeTestPath, 900) }
            val scaleAnim = remember(activeTestPath) { Animatable(0.06f) }
            val alphaAnim = remember(activeTestPath) { Animatable(0f) }
            LaunchedEffect(activeTestPath) {
                alphaAnim.snapTo(1f)
                scaleAnim.animateTo(1.06f, spring(dampingRatio = 0.52f, stiffness = Spring.StiffnessMedium))
                delay(650L)
                alphaAnim.animateTo(0f, tween(180))
                testImagePath = null
            }
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.72f * alphaAnim.value))
                    .clickable { testImagePath = null },
                contentAlignment = Alignment.Center
            ) {
                if (testBmp != null) {
                    Image(
                        bitmap = testBmp.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = scaleAnim.value
                                scaleY = scaleAnim.value
                                alpha = alphaAnim.value
                            }
                    )
                }
            }
        }
    }
}
