package com.lixiang.traffic

import android.app.AppOpsManager
import android.app.DatePickerDialog
import android.app.usage.NetworkStats
import android.app.usage.NetworkStatsManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.net.ConnectivityManager
import android.os.Bundle
import android.os.Process
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import java.text.SimpleDateFormat
import java.util.*

private const val APP_VERSION_TAG = "v2.3"
private const val UID_UNACCOUNTED = -999

enum class NetTab { SIM, WIFI }
enum class PeriodType(val title: String) {
    TODAY("Сегодня"),
    DAYS_7("7 дней"),
    DAYS_30("30 дней"),
    DAYS_90("90 дней"),
    FROM_1ST("С 1-го"),
    CUSTOM("Даты")
}

data class AppUsageRow(
    val uid: Int,
    val name: String,
    val icon: Drawable?,
    val rxTotal: Long,
    val txTotal: Long,
    val rxBg: Long,
    val txBg: Long
) {
    val total: Long get() = rxTotal + txTotal
    val bgTotal: Long get() = rxBg + txBg
}

data class TrafficSnapshot(
    val simTotal: Long = 0L,
    val wifiTotal: Long = 0L,
    val rxBytes: Long = 0L,
    val txBytes: Long = 0L,
    val apps: List<AppUsageRow> = emptyList(),
    val updatedAt: String = ""
)

private data class UiPalette(
    val bg: Color,
    val card: Color,
    val surfaceAlt: Color,
    val border: Color,
    val textMain: Color,
    val textMuted: Color,
    val accentBlue: Color,
    val accentBlueSoft: Color,
    val ringGreen: Color
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(android.graphics.Color.parseColor("#0B0F17")),
            navigationBarStyle = SystemBarStyle.dark(android.graphics.Color.parseColor("#0B0F17"))
        )
        window.decorView.setBackgroundColor(android.graphics.Color.parseColor("#0B0F17"))

        setContent {
            val config = LocalConfiguration.current
            val baseDensity = LocalDensity.current
            val scaleFactor = (config.screenWidthDp / 1280f).coerceIn(1.05f, 1.75f)
            val scaledDensity = remember(baseDensity, scaleFactor) {
                Density(
                    density = baseDensity.density * scaleFactor,
                    fontScale = (baseDensity.fontScale * (1.02f + 0.16f * (scaleFactor - 1f))).coerceIn(1.05f, 1.45f)
                )
            }
            CompositionLocalProvider(LocalDensity provides scaledDensity) {
                TrafficDashboardApp(
                    onThemeChanged = { isDark ->
                        val hex = if (isDark) "#0B0F17" else "#F1F5F9"
                        val colorInt = android.graphics.Color.parseColor(hex)
                        window.decorView.setBackgroundColor(colorInt)
                        enableEdgeToEdge(
                            statusBarStyle = if (isDark) SystemBarStyle.dark(colorInt) else SystemBarStyle.light(colorInt, colorInt),
                            navigationBarStyle = if (isDark) SystemBarStyle.dark(colorInt) else SystemBarStyle.light(colorInt, colorInt)
                        )
                    }
                )
            }
        }
    }
}

@Composable
fun TrafficDashboardApp(onThemeChanged: (Boolean) -> Unit = {}) {
    val context = LocalContext.current
    var darkTheme by remember { mutableStateOf(true) }
    var hasPermission by remember { mutableStateOf(hasUsageStatsPermission(context)) }
    var netTab by remember { mutableStateOf(NetTab.SIM) }
    var period by remember { mutableStateOf(PeriodType.DAYS_30) }
    var backgroundOnly by remember { mutableStateOf(false) }
    var showHelp by remember { mutableStateOf(false) }

    LaunchedEffect(darkTheme) {
        onThemeChanged(darkTheme)
    }

    val calendar = remember { Calendar.getInstance() }
    var customStartMillis by remember {
        mutableStateOf(calendar.apply { add(Calendar.DAY_OF_YEAR, -7) }.timeInMillis)
    }
    var customEndMillis by remember { mutableStateOf(System.currentTimeMillis()) }

    val (startMillis, endMillis) = remember(period, customStartMillis, customEndMillis) {
        computeRange(period, customStartMillis, customEndMillis)
    }

    var refreshTick by remember { mutableIntStateOf(0) }
    val snapshot by remember(hasPermission, netTab, startMillis, endMillis, refreshTick) {
        mutableStateOf(
            if (hasPermission) {
                loadTrafficSnapshot(context, netTab, startMillis, endMillis)
            } else {
                TrafficSnapshot(updatedAt = timeNow())
            }
        )
    }

    val palette = if (darkTheme) {
        UiPalette(
            bg = Color(0xFF0B0F17),
            card = Color(0xFF141B26),
            surfaceAlt = Color(0xFF1D2736),
            border = Color(0xFF2E3C52),
            textMain = Color(0xFFF1F5F9),
            textMuted = Color(0xFF94A3B8),
            accentBlue = Color(0xFF3B82F6),
            accentBlueSoft = Color(0xFF172554),
            ringGreen = Color(0xFF22C55E)
        )
    } else {
        UiPalette(
            bg = Color(0xFFF1F5F9),
            card = Color.White,
            surfaceAlt = Color(0xFFE2E8F0),
            border = Color(0xFFCBD5E1),
            textMain = Color(0xFF0F172A),
            textMuted = Color(0xFF475569),
            accentBlue = Color(0xFF2563EB),
            accentBlueSoft = Color(0xFFDBEAFE),
            ringGreen = Color(0xFF16A34A)
        )
    }

    val colorScheme = if (darkTheme) {
        darkColorScheme(
            background = palette.bg,
            surface = palette.card,
            surfaceVariant = palette.surfaceAlt,
            primary = palette.accentBlue,
            onBackground = palette.textMain,
            onSurface = palette.textMain
        )
    } else {
        lightColorScheme(
            background = palette.bg,
            surface = palette.card,
            surfaceVariant = palette.surfaceAlt,
            primary = palette.accentBlue,
            onBackground = palette.textMain,
            onSurface = palette.textMain
        )
    }

    MaterialTheme(colorScheme = colorScheme) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = palette.bg
        ) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .background(palette.bg)
                    .windowInsetsPadding(WindowInsets.safeDrawing)
                    .padding(18.dp),
                horizontalArrangement = Arrangement.spacedBy(18.dp)
            ) {
                // Левая панель
                Column(
                    modifier = Modifier
                        .width(292.dp)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(20.dp))
                        .background(palette.card)
                        .border(1.dp, palette.border, RoundedCornerShape(20.dp))
                        .padding(18.dp),
                    verticalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Мой трафик",
                                fontSize = 28.sp,
                                fontWeight = FontWeight.Bold,
                                color = palette.textMain
                            )
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(palette.surfaceAlt)
                                    .border(1.dp, palette.border, RoundedCornerShape(8.dp))
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = APP_VERSION_TAG,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = palette.accentBlue
                                )
                            }
                        }

                        SourceCard(
                            title = "SIM",
                            valueText = formatBytes(snapshot.simTotal),
                            selected = netTab == NetTab.SIM,
                            palette = palette,
                            onClick = { netTab = NetTab.SIM }
                        )

                        SourceCard(
                            title = "Wi-Fi",
                            valueText = formatBytes(snapshot.wifiTotal),
                            selected = netTab == NetTab.WIFI,
                            palette = palette,
                            onClick = { netTab = NetTab.WIFI }
                        )
                    }

                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(
                            onClick = { darkTheme = !darkTheme },
                            modifier = Modifier.fillMaxWidth().height(54.dp),
                            shape = RoundedCornerShape(14.dp)
                        ) {
                            Icon(
                                if (darkTheme) Icons.Outlined.LightMode else Icons.Outlined.DarkMode,
                                contentDescription = null,
                                modifier = Modifier.size(22.dp)
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(if (darkTheme) "Светлая тема" else "Тёмная тема", fontSize = 16.sp)
                        }

                        TextButton(
                            onClick = { showHelp = true },
                            modifier = Modifier.fillMaxWidth().height(50.dp)
                        ) {
                            Icon(Icons.Outlined.Info, contentDescription = null, modifier = Modifier.size(22.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Справка", fontSize = 17.sp, color = palette.textMuted)
                        }
                    }
                }

                // Правая основная область
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    // Верхняя панель периодов
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .background(palette.card)
                            .border(1.dp, palette.border, RoundedCornerShape(18.dp))
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            modifier = Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            PeriodType.entries.forEach { item ->
                                val active = period == item
                                FilterChip(
                                    selected = active,
                                    onClick = {
                                        period = item
                                        if (item == PeriodType.CUSTOM) {
                                            pickDate(context, customStartMillis) { picked ->
                                                customStartMillis = picked
                                                pickDate(context, customEndMillis) { endPicked ->
                                                    customEndMillis = endPicked + 86_399_000L
                                                }
                                            }
                                        }
                                    },
                                    colors = FilterChipDefaults.filterChipColors(
                                        containerColor = palette.surfaceAlt,
                                        labelColor = palette.textMain,
                                        selectedContainerColor = palette.accentBlueSoft,
                                        selectedLabelColor = palette.textMain
                                    ),
                                    label = {
                                        Text(
                                            text = item.title,
                                            fontSize = 16.sp,
                                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal
                                        )
                                    }
                                )
                            }
                        }

                        Spacer(Modifier.width(12.dp))

                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "${formatDateShort(startMillis)}–${formatDateShort(endMillis)} •${snapshot.updatedAt}",
                                fontSize = 15.sp,
                                color = palette.textMuted,
                                maxLines = 1
                            )
                            IconButton(onClick = {
                                hasPermission = hasUsageStatsPermission(context)
                                refreshTick++
                            }) {
                                Icon(Icons.Outlined.Refresh, contentDescription = "Обновить", tint = palette.textMain, modifier = Modifier.size(26.dp))
                            }
                        }
                    }

                    if (!hasPermission) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(20.dp))
                                .background(palette.card)
                                .padding(32.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                                Text("Нужен доступ к статистике использования", fontSize = 26.sp, fontWeight = FontWeight.Bold, color = palette.textMain)
                                Text(
                                    "Выдайте право через ADB: appops set --user 0 com.lixiang.traffic GET_USAGE_STATS allow",
                                    color = palette.textMuted,
                                    fontSize = 17.sp
                                )
                                Button(onClick = { context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }) {
                                    Text("Открыть настройки", fontSize = 18.sp)
                                }
                            }
                        }
                    } else {
                        Row(
                            modifier = Modifier.fillMaxSize(),
                            horizontalArrangement = Arrangement.spacedBy(18.dp)
                        ) {
                            val activeTotal = if (netTab == NetTab.SIM) snapshot.simTotal else snapshot.wifiTotal
                            Column(
                                modifier = Modifier
                                    .weight(0.38f)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(20.dp))
                                    .background(palette.card)
                                    .border(1.dp, palette.border, RoundedCornerShape(20.dp))
                                    .padding(22.dp),
                                horizontalAlignment = Alignment.CenterHorizontally,
                                verticalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "Всего по ${if (netTab == NetTab.SIM) "SIM" else "Wi-Fi"}",
                                    fontSize = 19.sp,
                                    color = palette.textMuted
                                )

                                Box(contentAlignment = Alignment.Center, modifier = Modifier.size(250.dp)) {
                                    val rxRatio = if (activeTotal > 0) snapshot.rxBytes.toFloat() / activeTotal else 0.5f
                                    Canvas(modifier = Modifier.fillMaxSize()) {
                                        val stroke = 26.dp.toPx()
                                        val inset = stroke / 2f
                                        val arcSize = Size(size.width - stroke, size.height - stroke)
                                        drawArc(
                                            color = palette.accentBlue,
                                            startAngle = -90f,
                                            sweepAngle = 360f * rxRatio,
                                            useCenter = false,
                                            topLeft = Offset(inset, inset),
                                            size = arcSize,
                                            style = Stroke(width = stroke, cap = StrokeCap.Round)
                                        )
                                        drawArc(
                                            color = palette.ringGreen,
                                            startAngle = -90f + 360f * rxRatio,
                                            sweepAngle = 360f * (1f - rxRatio),
                                            useCenter = false,
                                            topLeft = Offset(inset, inset),
                                            size = arcSize,
                                            style = Stroke(width = stroke, cap = StrokeCap.Round)
