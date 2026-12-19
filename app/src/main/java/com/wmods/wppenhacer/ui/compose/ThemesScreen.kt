package com.wmods.wppenhacer.ui.compose

import android.content.Context
import android.content.Intent
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.runtime.remember
import androidx.compose.material3.Slider
import androidx.compose.foundation.Image
import android.graphics.BitmapFactory
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.preference.PreferenceManager
import com.wmods.wppenhacer.R
import com.wmods.wppenhacer.activities.FloatingBarActivity
import com.wmods.wppenhacer.activities.ManualColorsActivity
import com.wmods.wppenhacer.activities.MaterialExpressiveActivity

class ThemesPrefs(ctx: Context) {
    private val sp = PreferenceManager.getDefaultSharedPreferences(ctx)

    private val initialTheme: String = run {
        val saved = sp.getString("active_ui_theme", null)
        when {
            !saved.isNullOrBlank() -> saved
            sp.getBoolean("skeuoui_enabled", false) -> "skeuoui"
            sp.getBoolean("miuix_enabled", false) -> "miuix"
            sp.getBoolean("ios27_enabled", false) -> "ios27"
            sp.getBoolean("me_enabled", false) -> "material_expressive"
            else -> "default"
        }
    }

    val activeTheme = TextState(sp, "active_ui_theme", initialTheme)

    // iOS 27 fine-grained toggles
    val ios27OledCanvas = BoolState(sp, "ios27_oled_canvas", true)
    val ios27HeaderSearch = BoolState(sp, "ios27_header_search", true)
    val ios27TranslucentHeader = BoolState(sp, "ios27_translucent_header", true)
    val ios27DockSearch = BoolState(sp, "fbb_dock_search", false)
    val ios27DockPreset = TextState(sp, "fbb_preset", "liquid")
    val ios27HideExtraIcons = BoolState(sp, "ios27_hide_extra_icons", false)
    val ios27GlassChat = BoolState(sp, "liquid_glass_chat", true)
    val ios27GlassChatLegacy = BoolState(sp, "ios27_glass_chat", true)
    val ios27GlassOverlays = BoolState(sp, "ios27_glass_overlays", true)
    val ios27GlassFabs = BoolState(sp, "ios27_glass_fabs", true)
    val ios27Bubbles = BoolState(sp, "ios27_bubbles", true)
    val ios27Typography = BoolState(sp, "ios27_typography", true)
    val ios27ContactCards = BoolState(sp, "ios27_contact_cards", true)

    val miuixWallpaperEnabled = BoolState(sp, "miuix_wallpaper_enabled", true)
    val miuixWallpaperId = TextState(sp, "miuix_wallpaper_id", "wp1")
    val miuixWallpaperDim = IntState(sp, "miuix_wallpaper_dim", 38)
    val miuixAccentMode = TextState(sp, "miuix_accent_mode", "blue")
    val miuixTypography = BoolState(sp, "miuix_typography", true)
    val miuixDialogs = BoolState(sp, "miuix_dialogs", true)
    val miuixSquircleUi = BoolState(sp, "miuix_squircle_ui", true)
    val miuixBubbles = BoolState(sp, "miuix_bubbles", true)

    val skeuoWallpaperEnabled = BoolState(sp, "skeuoui_wallpaper_enabled", true)
    val skeuoWallpaperId = TextState(sp, "skeuoui_wallpaper_id", "wp1")
    val skeuoWallpaperDim = IntState(sp, "skeuoui_wallpaper_dim", 42)
    val skeuoAccentMode = TextState(sp, "skeuoui_accent_mode", "green")
    val skeuoDockMaterial = TextState(sp, "skeuoui_dock_material", "glass")
    val skeuoDialogs = BoolState(sp, "skeuoui_dialogs", true)
    val skeuoTactileUi = BoolState(sp, "skeuoui_tactile_ui", true)
    val skeuoBubbles = BoolState(sp, "skeuoui_bubbles", true)

    fun selectTheme(themeId: String) {
        activeTheme.value = themeId
        val editor = sp.edit()
        when (themeId) {
            "skeuoui" -> {
                editor.putBoolean("skeuoui_enabled", true)
                editor.putBoolean("miuix_enabled", false)
                editor.putBoolean("ios27_enabled", false)
                editor.putBoolean("me_enabled", false)
                editor.putBoolean("liquid_glass_chat", false)
                editor.putBoolean("floating_bottom_bar", true)
                editor.putString("fbb_preset", "skeuoui")
                editor.putInt("floating_bottom_bar_radius", 0)
                editor.putInt("fbb_bottom_margin", 0)
                editor.putInt("fbb_side_margin", 0)
                editor.putInt("fbb_pad_v", 6)
                editor.putInt("fbb_pad_h", 4)
                editor.putString("fbb_indicator", "skeuoui")
                editor.putBoolean("fbb_glass", false)
                editor.putBoolean("fbb_shadow", true)
                editor.putInt("fbb_indicator_color", 0)
                editor.putInt("fbb_icon_selected", 0)
                editor.putInt("fbb_icon_unselected", 0)
            }
            "miuix" -> {
                editor.putBoolean("skeuoui_enabled", false)
                editor.putBoolean("miuix_enabled", true)
                editor.putBoolean("ios27_enabled", false)
                editor.putBoolean("me_enabled", false)
                editor.putBoolean("liquid_glass_chat", false)
                editor.putBoolean("floating_bottom_bar", true)
                editor.putString("fbb_preset", "miuix")
                editor.putInt("floating_bottom_bar_radius", 30)
                editor.putInt("fbb_bottom_margin", 10)
                editor.putInt("fbb_side_margin", 10)
                editor.putInt("fbb_pad_v", 5)
                editor.putInt("fbb_pad_h", 6)
                editor.putString("fbb_indicator", "miuix")
                editor.putBoolean("fbb_glass", true)
                editor.putInt("fbb_glass_alpha", 28)
                editor.putBoolean("fbb_shadow", true)
                editor.putInt("fbb_indicator_color", 0)
                editor.putInt("fbb_icon_selected", 0)
                editor.putInt("fbb_icon_unselected", 0)
            }
            "material_expressive" -> {
                editor.putBoolean("skeuoui_enabled", false)
                editor.putBoolean("miuix_enabled", false)
                editor.putBoolean("me_enabled", true)
                editor.putBoolean("ios27_enabled", false)
                // Clean up iOS 27 chat glass & apply Material You signature Pill Dock (freely editable afterwards)
                editor.putBoolean("liquid_glass_chat", false)
                editor.putBoolean("floating_bottom_bar", true)
                editor.putString("fbb_preset", "material_pill")
                editor.putInt("floating_bottom_bar_radius", 42)
                editor.putInt("fbb_bottom_margin", 14)
                editor.putInt("fbb_side_margin", 16)
                editor.putInt("fbb_pad_v", 6)
                editor.putInt("fbb_pad_h", 6)
                editor.putString("fbb_indicator", "material_pill")
                editor.putBoolean("fbb_glass", false)
                editor.putBoolean("fbb_shadow", true)
                editor.putInt("fbb_indicator_color", 0)
                editor.putInt("fbb_icon_selected", 0)
                editor.putInt("fbb_icon_unselected", 0)
            }
            "ios27" -> {
                val keepStock = sp.getString("fbb_preset", "liquid") == "ios_stock"
                editor.putBoolean("skeuoui_enabled", false)
                editor.putBoolean("miuix_enabled", false)
                editor.putBoolean("me_enabled", false)
                editor.putBoolean("ios27_enabled", true)
                // Apply iOS 27 signature Liquid Glass Dock + chat islands + iOS context menu
                editor.putBoolean("liquid_glass_chat", true)
                editor.putBoolean("ios27_glass_chat", true)
                editor.putBoolean("floatingmenu", true)
                editor.putBoolean("floating_bottom_bar", true)
                editor.putBoolean("fbb_dock_search", true)
                if (keepStock) {
                    editor.putString("fbb_preset", "ios_stock")
                    editor.putInt("floating_bottom_bar_radius", 36)
                    editor.putInt("fbb_bottom_margin", 16)
                    editor.putInt("fbb_side_margin", 12)
                    editor.putInt("fbb_pad_v", 3)
                    editor.putInt("fbb_pad_h", 4)
                    editor.putString("fbb_indicator", "ios_stock")
                    editor.putBoolean("fbb_glass", true)
                    editor.putInt("fbb_glass_alpha", 58)
                } else {
                    editor.putString("fbb_preset", "liquid")
                    editor.putInt("floating_bottom_bar_radius", 34)
                    editor.putInt("fbb_bottom_margin", 18)
                    editor.putInt("fbb_side_margin", 14)
                    editor.putInt("fbb_pad_v", 4)
                    editor.putInt("fbb_pad_h", 6)
                    editor.putString("fbb_indicator", "oval")
                    editor.putBoolean("fbb_glass", true)
                    editor.putInt("fbb_glass_alpha", 22)
                }
                editor.putBoolean("fbb_shadow", true)
                editor.putInt("fbb_indicator_color", 0)
                editor.putInt("fbb_icon_selected", 0)
                editor.putInt("fbb_icon_unselected", 0)
                ios27DockPreset.value = if (keepStock) "ios_stock" else "liquid"
                ios27DockSearch.value = true
            }
            else -> {
                editor.putBoolean("skeuoui_enabled", false)
                editor.putBoolean("miuix_enabled", false)
                editor.putBoolean("me_enabled", false)
                editor.putBoolean("ios27_enabled", false)
                editor.putBoolean("liquid_glass_chat", false)
                editor.putBoolean("floating_bottom_bar", false)
                editor.putString("fbb_preset", "classic")
            }
        }
        editor.apply()
    }

    fun selectIos27DockStyle(styleId: String) {
        val stock = styleId == "ios_stock"
        ios27DockPreset.value = if (stock) "ios_stock" else "liquid"
        val editor = sp.edit()
        editor.putBoolean("floating_bottom_bar", true)
        if (stock) {
            editor.putString("fbb_preset", "ios_stock")
            editor.putInt("floating_bottom_bar_radius", 36)
            editor.putInt("fbb_bottom_margin", 16)
            editor.putInt("fbb_side_margin", 12)
            editor.putInt("fbb_pad_v", 3)
            editor.putInt("fbb_pad_h", 4)
            editor.putString("fbb_indicator", "ios_stock")
            editor.putBoolean("fbb_glass", true)
            editor.putInt("fbb_glass_alpha", 58)
            editor.putBoolean("fbb_shadow", true)
            editor.putBoolean("fbb_dock_search", true)
            ios27DockSearch.value = true
        } else {
            editor.putString("fbb_preset", "liquid")
            editor.putInt("floating_bottom_bar_radius", 34)
            editor.putInt("fbb_bottom_margin", 18)
            editor.putInt("fbb_side_margin", 14)
            editor.putInt("fbb_pad_v", 4)
            editor.putInt("fbb_pad_h", 6)
            editor.putString("fbb_indicator", "oval")
            editor.putBoolean("fbb_glass", true)
            editor.putInt("fbb_glass_alpha", 22)
            editor.putBoolean("fbb_shadow", true)
        }
        editor.putInt("fbb_indicator_color", 0)
        editor.putInt("fbb_icon_selected", 0)
        editor.putInt("fbb_icon_unselected", 0)
        editor.apply()
    }
}

@Composable
fun ThemesScreen(prefs: ThemesPrefs, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val cs = MaterialTheme.colorScheme
    val scroll = rememberScrollState()
    val current = prefs.activeTheme.value

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(cs.background)
            .statusBarsPadding()
            .navigationBarsPadding()
    ) {
        // Top bar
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
            Column(modifier = Modifier.padding(start = 4.dp)) {
                Text(
                    text = stringResource(R.string.themes_center_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = cs.onBackground
                )
                Text(
                    text = stringResource(R.string.themes_center_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = cs.onSurfaceVariant
                )
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(scroll)
                .padding(horizontal = 16.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // SkeuoUI (iOS 6 Classic) Theme Card
            ThemePackCard(
                title = stringResource(R.string.theme_skeuoui_title),
                badge = "NEW",
                description = stringResource(R.string.theme_skeuoui_desc),
                selected = current == "skeuoui",
                onSelect = { prefs.selectTheme("skeuoui") },
                preview = { SkeuoUiMiniPreview(prefs.skeuoDockMaterial.value == "metal") },
                footer = {
                    if (current == "skeuoui") {
                        Spacer(Modifier.height(10.dp))
                        SkeuoUiOptionsPanel(prefs) {
                            ctx.startActivity(Intent(ctx, FloatingBarActivity::class.java))
                        }
                    }
                },
            )

            // 0) MIUIx (MIUI 12-14) Theme Card
            ThemePackCard(
                title = stringResource(R.string.theme_miuix_title),
                badge = "BETA",
                description = stringResource(R.string.theme_miuix_desc),
                selected = current == "miuix",
                onSelect = { prefs.selectTheme("miuix") },
                preview = { MiuixMiniPreview(prefs.miuixAccentMode.value == "green") },
                footer = {
                    if (current == "miuix") {
                        Spacer(Modifier.height(10.dp))
                        MiuixOptionsPanel(prefs) {
                            ctx.startActivity(Intent(ctx, FloatingBarActivity::class.java))
                        }
                    }
                }
            )

            // 1) iOS 27 (Liquid Glass) Theme Card
            ThemePackCard(
                title = stringResource(R.string.theme_ios27_title),
                badge = "NEW",
                description = stringResource(R.string.theme_ios27_desc),
                selected = current == "ios27",
                onSelect = { prefs.selectTheme("ios27") },
                preview = { Ios27MiniPreview(prefs.ios27DockPreset.value == "ios_stock") },
                footer = {
                    if (current == "ios27") {
                        Spacer(Modifier.height(10.dp))
                        Ios27OptionsPanel(prefs) {
                            ctx.startActivity(Intent(ctx, FloatingBarActivity::class.java))
                        }
                    }
                }
            )

            // 2) Material 3 Expressive (Android 16 QPR2) Card
            ThemePackCard(
                title = stringResource(R.string.wpme_title),
                badge = "A16",
                description = stringResource(R.string.wpme_entry_summary),
                selected = current == "material_expressive",
                onSelect = { prefs.selectTheme("material_expressive") },
                preview = { MaterialExpressiveMiniPreview() },
                footer = {
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        OutlinedButton(
                            onClick = {
                                if (current != "material_expressive") {
                                    prefs.selectTheme("material_expressive")
                                }
                                ctx.startActivity(Intent(ctx, MaterialExpressiveActivity::class.java))
                            },
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Text(stringResource(R.string.theme_customize_btn))
                        }
                    }
                }
            )

            // 3) Default (Stock WhatsApp) Card
            ThemePackCard(
                title = stringResource(R.string.theme_default_title),
                badge = null,
                description = stringResource(R.string.theme_default_desc),
                selected = current == "default",
                onSelect = { prefs.selectTheme("default") },
                preview = null,
                footer = null
            )

            // 4) Unified Tools Card: Floating Bar + Manual Colors/Monet/Bubbles
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = cs.surfaceVariant.copy(alpha = 0.45f),
                border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.45f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = stringResource(R.string.theme_tools_section_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSurface
                    )
                    if (current == "ios27" || current == "miuix") {
                        Text(
                            text = stringResource(if (current == "miuix") R.string.theme_miuix_conflict_note else R.string.theme_ios27_conflict_note),
                            style = MaterialTheme.typography.bodySmall,
                            color = cs.primary
                        )
                    }
                    OutlinedButton(
                        onClick = { ctx.startActivity(Intent(ctx, FloatingBarActivity::class.java)) },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.wpfb_title))
                    }
                    OutlinedButton(
                        onClick = { ctx.startActivity(Intent(ctx, ManualColorsActivity::class.java)) },
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(stringResource(R.string.theme_manual_colors_title))
                    }
                }
            }

            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun ThemePackCard(
    title: String,
    badge: String?,
    description: String,
    selected: Boolean,
    onSelect: () -> Unit,
    preview: (@Composable () -> Unit)?,
    footer: (@Composable () -> Unit)?
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = if (selected) cs.primaryContainer.copy(alpha = 0.36f) else cs.surfaceVariant.copy(alpha = 0.5f),
        border = BorderStroke(
            width = if (selected) 2.dp else 1.dp,
            color = if (selected) cs.primary else cs.outlineVariant.copy(alpha = 0.45f)
        ),
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .clickable { onSelect() }
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            if (preview != null) {
                preview()
                Spacer(Modifier.height(12.dp))
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = title,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = cs.onSurface
                        )
                        if (badge != null) {
                            Box(
                                modifier = Modifier
                                    .background(cs.primary, RoundedCornerShape(8.dp))
                                    .padding(horizontal = 7.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = badge,
                                    color = cs.onPrimary,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(3.dp))
                    Text(
                        text = description,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onSurfaceVariant
                    )
                }
                Spacer(Modifier.width(10.dp))
                Box(
                    modifier = Modifier
                        .background(
                            if (selected) cs.primary else cs.surfaceVariant,
                            RoundedCornerShape(14.dp)
                        )
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = if (selected) stringResource(R.string.theme_active_badge) else stringResource(R.string.theme_apply_btn),
                        color = if (selected) cs.onPrimary else cs.onSurfaceVariant,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }
            }
            if (footer != null) footer()
        }
    }
}

@Composable
private fun Ios27MiniPreview(stockDock: Boolean = false) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(136.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(
                Brush.linearGradient(
                    listOf(Color(0xFF000000), Color(0xFF0A141E), Color(0xFF000000))
                )
            )
            .border(1.dp, Color(0x33FFFFFF), RoundedCornerShape(18.dp))
            .padding(12.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Top iOS Large Title + Glass Search Pill
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Chats",
                        color = Color.White,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Box(
                        modifier = Modifier
                            .size(22.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF30D158))
                    )
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(22.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(Color(0x33FFFFFF))
                        .border(0.8.dp, Color(0x40FFFFFF), RoundedCornerShape(11.dp))
                )
            }

            // Middle mock chat bubbles
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Box(
                    modifier = Modifier
                        .width(108.dp)
                        .height(22.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(Color(0xFF1F2225))
                        .border(0.7.dp, Color(0x2BFFFFFF), RoundedCornerShape(11.dp))
                )
                Box(
                    modifier = Modifier
                        .width(96.dp)
                        .height(22.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(Color(0xFF005C4B))
                        .border(0.7.dp, Color(0x33FFFFFF), RoundedCornerShape(11.dp))
                )
            }

            // Bottom Liquid Glass floating tab bar
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(28.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            if (stockDock) {
                                Brush.verticalGradient(listOf(Color(0xB82E3036), Color(0xB8202226)))
                            } else {
                                Brush.verticalGradient(listOf(Color(0x55FFFFFF), Color(0x28FFFFFF)))
                            }
                        )
                        .border(1.dp, Color(if (stockDock) 0x52FFFFFF else 0x66FFFFFF), RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(
                            modifier = Modifier
                                .width(if (stockDock) 38.dp else 42.dp)
                                .height(if (stockDock) 22.dp else 16.dp)
                                .clip(CircleShape)
                                .background(if (stockDock) Color(0xCC0D0E10) else Color(0x4D30D158))
                        )
                        Box(Modifier.size(10.dp).clip(CircleShape).background(Color(0x88FFFFFF)))
                        Box(Modifier.size(10.dp).clip(CircleShape).background(Color(0x88FFFFFF)))
                        Box(Modifier.size(10.dp).clip(CircleShape).background(Color(0x88FFFFFF)))
                    }
                }
                if (stockDock) {
                    Box(
                        modifier = Modifier
                            .size(28.dp)
                            .clip(CircleShape)
                            .background(Color(0xB8282A2E))
                            .border(1.dp, Color(0x52FFFFFF), CircleShape),
                        contentAlignment = Alignment.Center
                    ) {
                        Box(Modifier.size(10.dp).border(1.4.dp, Color.White, CircleShape))
                    }
                }
            }
        }
    }
}

@Composable
private fun MaterialExpressiveMiniPreview() {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(92.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(Color(0xFF101720))
            .border(1.dp, Color(0x2A78B8FF), RoundedCornerShape(18.dp))
            .padding(12.dp)
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(28.dp)
                    .clip(RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp, bottomStart = 5.dp, bottomEnd = 5.dp))
                    .background(Color(0xFF1D2938))
            )
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(28.dp)
                    .clip(RoundedCornerShape(topStart = 5.dp, topEnd = 5.dp, bottomStart = 14.dp, bottomEnd = 14.dp))
                    .background(Color(0xFF1D2938))
            )
        }
    }
}

@Composable
private fun Ios27OptionsPanel(prefs: ThemesPrefs, onOpenFloatingBar: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(18.dp),
        color = cs.surface.copy(alpha = 0.72f),
        border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.4f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = stringResource(R.string.theme_ios27_options_header),
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = cs.primary,
                modifier = Modifier.padding(bottom = 4.dp)
            )
            Text(
                text = stringResource(R.string.ios27_dock_style_label),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf(
                    "liquid" to R.string.ios27_dock_style_liquid,
                    "ios_stock" to R.string.ios27_dock_style_stock,
                ).forEach { (id, lbl) ->
                    val sel = if (id == "ios_stock") {
                        prefs.ios27DockPreset.value == "ios_stock"
                    } else {
                        prefs.ios27DockPreset.value != "ios_stock"
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (sel) cs.primaryContainer else cs.surfaceVariant.copy(alpha = 0.5f),
                        border = BorderStroke(1.dp, if (sel) cs.primary else cs.outlineVariant),
                        modifier = Modifier
                            .weight(1f)
                            .clickable { prefs.selectIos27DockStyle(id) }
                    ) {
                        Box(Modifier.padding(vertical = 8.dp, horizontal = 6.dp), contentAlignment = Alignment.Center) {
                            Text(
                                text = stringResource(lbl),
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium,
                                color = if (sel) cs.onPrimaryContainer else cs.onSurface
                            )
                        }
                    }
                }
            }
            ThemeToggleRow(
                title = stringResource(R.string.ios27_opt_oled),
                checked = prefs.ios27OledCanvas.value,
                onChange = { prefs.ios27OledCanvas.value = it }
            )
            ThemeToggleRow(
                title = stringResource(R.string.ios27_opt_header_search),
                checked = prefs.ios27HeaderSearch.value,
                onChange = { prefs.ios27HeaderSearch.value = it }
            )
            ThemeToggleRow(
                title = stringResource(R.string.ios27_opt_translucent_header),
                checked = prefs.ios27TranslucentHeader.value,
                onChange = { prefs.ios27TranslucentHeader.value = it }
            )
            ThemeToggleRow(
                title = stringResource(R.string.ios27_opt_dock_search),
                checked = prefs.ios27DockSearch.value,
                onChange = { prefs.ios27DockSearch.value = it }
            )
            ThemeToggleRow(
                title = stringResource(R.string.ios27_opt_hide_extra_icons),
                checked = prefs.ios27HideExtraIcons.value,
                onChange = { prefs.ios27HideExtraIcons.value = it }
            )
            ThemeToggleRow(
                title = stringResource(R.string.ios27_opt_glass_chat),
                checked = prefs.ios27GlassChat.value,
                onChange = {
                    prefs.ios27GlassChat.value = it
                    prefs.ios27GlassChatLegacy.value = it
                }
            )
            ThemeToggleRow(
                title = stringResource(R.string.ios27_opt_glass_overlays),
                checked = prefs.ios27GlassOverlays.value,
                onChange = { prefs.ios27GlassOverlays.value = it }
            )
            ThemeToggleRow(
                title = stringResource(R.string.ios27_opt_glass_fabs),
                checked = prefs.ios27GlassFabs.value,
                onChange = { prefs.ios27GlassFabs.value = it }
            )
            ThemeToggleRow(
                title = stringResource(R.string.ios27_opt_bubbles),
                checked = prefs.ios27Bubbles.value,
                onChange = { prefs.ios27Bubbles.value = it }
            )
            ThemeToggleRow(
                title = stringResource(R.string.ios27_opt_typography),
                checked = prefs.ios27Typography.value,
                onChange = { prefs.ios27Typography.value = it }
            )
            ThemeToggleRow(
                title = stringResource(R.string.ios27_opt_contact_cards),
                checked = prefs.ios27ContactCards.value,
                onChange = { prefs.ios27ContactCards.value = it }
            )
            Spacer(Modifier.height(6.dp))
            Button(
                onClick = onOpenFloatingBar,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.ios27_tweak_floating_bar))
            }
        }
    }
}

@Composable
private fun ThemeToggleRow(
    title: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit
) {
    val cs = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.bodyMedium,
            color = cs.onSurface,
            modifier = Modifier.weight(1f)
        )
        Switch(checked = checked, onCheckedChange = onChange)
    }
}

@Composable
private fun SkeuoUiMiniPreview(metalDock: Boolean) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(118.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(
                Brush.verticalGradient(
                    listOf(Color(0xFF4F7291), Color(0xFF2C4A66), Color(0xFF1A2F44))
                )
            )
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            listOf(Color(0xFF9EB0C7), Color(0xFF6B84A6), Color(0xFF536C8E))
                        )
                    )
                    .padding(horizontal = 10.dp, vertical = 5.dp)
            ) {
                Text(
                    text = "WhatsApp",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
            }
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = Color(0xDC112247),
                border = BorderStroke(1.5.dp, Color(0xEBEBF2FA)),
                modifier = Modifier
                    .padding(horizontal = 24.dp)
                    .fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("iOS 6 Alert", style = MaterialTheme.typography.labelSmall, fontWeight = FontWeight.Bold, color = Color.White)
                    Surface(shape = RoundedCornerShape(5.dp), color = Color(0xCC6282B0), border = BorderStroke(1.dp, Color(0x99D8E4F5))) {
                        Text("OK", style = MaterialTheme.typography.labelSmall, color = Color.White, modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp))
                    }
                }
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(26.dp)
                    .background(
                        Brush.verticalGradient(
                            if (metalDock) listOf(Color(0xFFD4D8DE), Color(0xFF9EA5AE), Color(0xFF606872))
                            else listOf(Color(0xCCF2F6FA), Color(0xB8B8C2CE), Color(0xEE66707C))
                        )
                    )
                    .padding(horizontal = 18.dp, vertical = 5.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    repeat(4) { idx ->
                        Box(
                            Modifier
                                .size(14.dp)
                                .clip(RoundedCornerShape(4.dp))
                                .background(if (idx == 0) Color(0xFF4CD964) else Color.White.copy(alpha = 0.85f))
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SkeuoUiOptionsPanel(prefs: ThemesPrefs, onOpenFloatingBar: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val wpItems = listOf("none", "wp1", "wp2", "wp3", "wp4")

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = cs.surface.copy(alpha = 0.72f),
        border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.4f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(stringResource(R.string.theme_skeuoui_options_header), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = cs.primary)
            Text(stringResource(R.string.skeuoui_wallpaper_picker), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                wpItems.forEach { wpId ->
                    val selected = if (wpId == "none") {
                        !prefs.skeuoWallpaperEnabled.value || prefs.skeuoWallpaperId.value == "none"
                    } else {
                        prefs.skeuoWallpaperEnabled.value && prefs.skeuoWallpaperId.value == wpId
                    }
                    val bmp = remember(wpId) {
                        if (wpId == "none") null else runCatching {
                            ctx.assets.open("skeuoui_wallpapers/$wpId.jpg").use { android.graphics.BitmapFactory.decodeStream(it) }
                        }.getOrNull()
                    }
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) cs.primary else cs.outlineVariant),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .clickable {
                                if (wpId == "none") {
                                    prefs.skeuoWallpaperEnabled.value = false
                                    prefs.skeuoWallpaperId.value = "none"
                                } else {
                                    prefs.skeuoWallpaperEnabled.value = true
                                    prefs.skeuoWallpaperId.value = wpId
                                }
                            }
                    ) {
                        if (bmp != null) {
                            Image(
                                bitmap = bmp.asImageBitmap(),
                                contentDescription = wpId,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                        } else {
                            Box(Modifier.fillMaxSize().background(Color(0xFF4A5058)), contentAlignment = Alignment.Center) {
                                Text(stringResource(R.string.skeuoui_wallpaper_off), style = MaterialTheme.typography.labelSmall, color = Color.White)
                            }
                        }
                    }
                }
            }

            if (prefs.skeuoWallpaperEnabled.value && prefs.skeuoWallpaperId.value != "none") {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(stringResource(R.string.skeuoui_wallpaper_dim), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
                    Text("${prefs.skeuoWallpaperDim.value}%", style = MaterialTheme.typography.labelSmall, color = cs.primary)
                }
                Slider(
                    value = prefs.skeuoWallpaperDim.value.toFloat(),
                    onValueChange = { prefs.skeuoWallpaperDim.value = it.toInt() },
                    valueRange = 8f..75f,
                )
            }

            Text(stringResource(R.string.skeuoui_accent_label), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                listOf(
                    "green" to R.string.skeuoui_accent_green,
                    "silver" to R.string.skeuoui_accent_silver,
                    "blue" to R.string.skeuoui_accent_blue,
                    "monet" to R.string.skeuoui_accent_monet,
                ).forEach { (id, lbl) ->
                    val sel = prefs.skeuoAccentMode.value == id
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (sel) cs.primaryContainer else cs.surfaceVariant.copy(alpha = 0.5f),
                        border = BorderStroke(1.dp, if (sel) cs.primary else cs.outlineVariant),
                        modifier = Modifier
                            .weight(1f)
                            .clickable { prefs.skeuoAccentMode.value = id }
                    ) {
                        Box(Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                            Text(stringResource(lbl), style = MaterialTheme.typography.labelSmall, color = if (sel) cs.onPrimaryContainer else cs.onSurface)
                        }
                    }
                }
            }

            Text(stringResource(R.string.skeuoui_dock_material), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("glass" to R.string.skeuoui_dock_glass, "metal" to R.string.skeuoui_dock_metal).forEach { (id, lbl) ->
                    val sel = prefs.skeuoDockMaterial.value == id
                    Surface(
                        shape = RoundedCornerShape(10.dp),
                        color = if (sel) cs.primaryContainer else cs.surfaceVariant.copy(alpha = 0.5f),
                        border = BorderStroke(1.dp, if (sel) cs.primary else cs.outlineVariant),
                        modifier = Modifier
                            .weight(1f)
                            .clickable { prefs.skeuoDockMaterial.value = id }
                    ) {
                        Box(Modifier.padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                            Text(stringResource(lbl), style = MaterialTheme.typography.labelMedium, color = if (sel) cs.onPrimaryContainer else cs.onSurface)
                        }
                    }
                }
            }

            listOf(
                Triple(R.string.skeuoui_opt_dialogs, prefs.skeuoDialogs.value) { v: Boolean -> prefs.skeuoDialogs.value = v },
                Triple(R.string.skeuoui_opt_tactile, prefs.skeuoTactileUi.value) { v: Boolean -> prefs.skeuoTactileUi.value = v },
                Triple(R.string.skeuoui_opt_bubbles, prefs.skeuoBubbles.value) { v: Boolean -> prefs.skeuoBubbles.value = v },
            ).forEach { (resId, checked, onChange) ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(stringResource(resId), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
                    Switch(checked = checked, onCheckedChange = onChange)
                }
            }

            OutlinedButton(
                onClick = onOpenFloatingBar,
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(stringResource(R.string.skeuoui_tweak_floating_bar))
            }
        }
    }
}

@Composable
private fun MiuixMiniPreview(greenAccent: Boolean) {
    val accent = if (greenAccent) Color(0xFF25D366) else Color(0xFF0D84FF)
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(118.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(
                Brush.linearGradient(
                    listOf(Color(0xFF2B6EF3), Color(0xFF5D6FE8), Color(0xFFE38EA8))
                )
            )
            .padding(10.dp)
    ) {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "WhatsApp",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = Color.White
                )
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    Box(Modifier.size(18.dp).clip(RoundedCornerShape(999.dp)).background(Color.White.copy(alpha = 0.28f)))
                    Box(Modifier.size(18.dp).clip(RoundedCornerShape(999.dp)).background(Color.White.copy(alpha = 0.28f)))
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Surface(
                    shape = RoundedCornerShape(999.dp),
                    color = Color.White.copy(alpha = 0.34f),
                    border = BorderStroke(1.3.dp, accent)
                ) {
                    Text("Chats", style = MaterialTheme.typography.labelSmall, color = Color.White, modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp))
                }
                Surface(shape = RoundedCornerShape(999.dp), color = Color.White.copy(alpha = 0.20f)) {
                    Text("Updates", style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.9f), modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp))
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Bottom
            ) {
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = Color.White.copy(alpha = 0.26f),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.45f)),
                    modifier = Modifier.weight(1f)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Box(Modifier.clip(RoundedCornerShape(10.dp)).background(Color.White.copy(alpha = 0.45f)).padding(horizontal = 10.dp, vertical = 3.dp)) {
                            Box(Modifier.size(width = 14.dp, height = 5.dp).clip(RoundedCornerShape(999.dp)).background(accent))
                        }
                        Box(Modifier.size(width = 14.dp, height = 5.dp).clip(RoundedCornerShape(999.dp)).background(Color.White.copy(alpha = 0.65f)))
                        Box(Modifier.size(width = 14.dp, height = 5.dp).clip(RoundedCornerShape(999.dp)).background(Color.White.copy(alpha = 0.65f)))
                    }
                }
                Spacer(Modifier.size(8.dp))
                Box(Modifier.size(26.dp).clip(RoundedCornerShape(9.dp)).background(accent))
            }
        }
    }
}

@Composable
private fun MiuixOptionsPanel(prefs: ThemesPrefs, onOpenFloatingBar: () -> Unit) {
    val cs = MaterialTheme.colorScheme
    val ctx = LocalContext.current
    val wpItems = listOf("none", "wp1", "wp2", "wp3", "wp4")

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = cs.surface.copy(alpha = 0.72f),
        border = BorderStroke(1.dp, cs.outlineVariant.copy(alpha = 0.4f)),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(stringResource(R.string.theme_miuix_options_header), style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold, color = cs.primary)
            Text(stringResource(R.string.miuix_wallpaper_picker), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                wpItems.forEach { wpId ->
                    val selected = if (wpId == "none") {
                        !prefs.miuixWallpaperEnabled.value || prefs.miuixWallpaperId.value == "none"
                    } else {
                        prefs.miuixWallpaperEnabled.value && prefs.miuixWallpaperId.value == wpId
                    }
                    val bmp = remember(wpId) {
                        if (wpId == "none") null else runCatching {
                            ctx.assets.open("miuix_wallpapers/$wpId.jpg").use {
                                BitmapFactory.decodeStream(it)?.asImageBitmap()
                            }
                        }.getOrNull()
                    }
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = cs.surfaceVariant,
                        border = BorderStroke(if (selected) 2.2.dp else 1.dp, if (selected) cs.primary else cs.outlineVariant.copy(alpha = 0.5f)),
                        modifier = Modifier.weight(1f).height(64.dp).clickable {
                            if (wpId == "none") {
                                prefs.miuixWallpaperEnabled.value = false
                                prefs.miuixWallpaperId.value = "none"
                            } else {
                                prefs.miuixWallpaperEnabled.value = true
                                prefs.miuixWallpaperId.value = wpId
                            }
                        }
                    ) {
                        if (bmp != null) {
                            Image(bitmap = bmp, contentDescription = wpId, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                        } else {
                            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                Text(stringResource(R.string.miuix_wallpaper_off), style = MaterialTheme.typography.labelSmall, color = cs.onSurfaceVariant)
                            }
                        }
                    }
                }
            }

            if (prefs.miuixWallpaperEnabled.value && prefs.miuixWallpaperId.value != "none") {
                Column {
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(stringResource(R.string.miuix_wallpaper_dim), style = MaterialTheme.typography.bodySmall, color = cs.onSurface)
                        Text("${prefs.miuixWallpaperDim.value}%", style = MaterialTheme.typography.labelMedium, color = cs.primary)
                    }
                    Slider(
                        value = prefs.miuixWallpaperDim.value.toFloat(),
                        onValueChange = { prefs.miuixWallpaperDim.value = it.toInt().coerceIn(10, 80) },
                        valueRange = 10f..80f
                    )
                }
            }

            Text(stringResource(R.string.miuix_accent_label), style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val isBlue = prefs.miuixAccentMode.value != "green"
                Surface(
                    onClick = { prefs.miuixAccentMode.value = "blue" },
                    shape = RoundedCornerShape(12.dp),
                    color = if (isBlue) Color(0xFF0D84FF).copy(alpha = 0.16f) else cs.surfaceVariant.copy(alpha = 0.5f),
                    border = BorderStroke(if (isBlue) 1.6.dp else 1.dp, if (isBlue) Color(0xFF0D84FF) else cs.outlineVariant),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(stringResource(R.string.miuix_accent_blue), style = MaterialTheme.typography.labelMedium, fontWeight = if (isBlue) FontWeight.Bold else FontWeight.Medium, color = if (isBlue) Color(0xFF0D84FF) else cs.onSurface, modifier = Modifier.padding(vertical = 9.dp, horizontal = 10.dp))
                }
                Surface(
                    onClick = { prefs.miuixAccentMode.value = "green" },
                    shape = RoundedCornerShape(12.dp),
                    color = if (!isBlue) Color(0xFF25D366).copy(alpha = 0.16f) else cs.surfaceVariant.copy(alpha = 0.5f),
                    border = BorderStroke(if (!isBlue) 1.6.dp else 1.dp, if (!isBlue) Color(0xFF25D366) else cs.outlineVariant),
                    modifier = Modifier.weight(1f)
                ) {
                    Text(stringResource(R.string.miuix_accent_green), style = MaterialTheme.typography.labelMedium, fontWeight = if (!isBlue) FontWeight.Bold else FontWeight.Medium, color = if (!isBlue) Color(0xFF25D366) else cs.onSurface, modifier = Modifier.padding(vertical = 9.dp, horizontal = 10.dp))
                }
            }

            ThemeToggleRow(stringResource(R.string.miuix_opt_misans), prefs.miuixTypography.value) { prefs.miuixTypography.value = it }
            ThemeToggleRow(stringResource(R.string.miuix_opt_dialogs), prefs.miuixDialogs.value) { prefs.miuixDialogs.value = it }
            ThemeToggleRow(stringResource(R.string.miuix_opt_squircle), prefs.miuixSquircleUi.value) { prefs.miuixSquircleUi.value = it }
            ThemeToggleRow(stringResource(R.string.miuix_opt_bubbles), prefs.miuixBubbles.value) { prefs.miuixBubbles.value = it }

            Spacer(Modifier.height(4.dp))
            Button(onClick = onOpenFloatingBar, shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.miuix_tweak_floating_bar))
            }
        }
    }
}
