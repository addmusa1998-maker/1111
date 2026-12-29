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

                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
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
                                text = "${formatDateShort(startMillis)}–${formatDateShort(endMillis)} • ${snapshot.updatedAt}",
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
                                        )
                                    }
                                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                        Text("Итого", fontSize = 16.sp, color = palette.textMuted)
                                        Text(
                                            text = formatBytes(activeTotal),
                                            fontSize = 34.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = palette.textMain
                                        )
                                    }
                                }

                                Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text("↓ Получено", color = palette.accentBlue, fontSize = 18.sp)
                                        Text(formatBytes(snapshot.rxBytes), fontWeight = FontWeight.SemiBold, fontSize = 18.sp, color = palette.textMain)
                                    }
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                        Text("↑ Отправлено", color = palette.ringGreen, fontSize = 18.sp)
                                        Text(formatBytes(snapshot.txBytes), fontWeight = FontWeight.SemiBold, fontSize = 18.sp, color = palette.textMain)
                                    }
                                }
                            }

                            val filteredApps = remember(snapshot.apps, backgroundOnly) {
                                snapshot.apps
                                    .map { row ->
                                        val value = if (backgroundOnly) row.bgTotal else row.total
                                        row to value
                                    }
                                    .filter { it.second > 0L }
                                    .sortedWith(
                                        compareByDescending<Pair<AppUsageRow, Long>> { it.second }
                                            .thenBy { it.first.uid }
                                            .thenBy { it.first.name }
                                    )
                            }
                            val sumList = filteredApps.sumOf { it.second }.coerceAtLeast(1L)
                            val listState = rememberLazyListState()

                            LaunchedEffect(netTab, period, startMillis, endMillis, backgroundOnly, refreshTick) {
                                listState.scrollToItem(0)
                            }

                            Column(
                                modifier = Modifier
                                    .weight(0.62f)
                                    .fillMaxHeight()
                                    .clip(RoundedCornerShape(20.dp))
                                    .background(palette.card)
                                    .border(1.dp, palette.border, RoundedCornerShape(20.dp))
                                    .padding(20.dp),
                                verticalArrangement = Arrangement.spacedBy(14.dp)
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column {
                                        Text("По приложениям", fontSize = 24.sp, fontWeight = FontWeight.Bold, color = palette.textMain)
                                        Text(
                                            "Сумма списка: ${formatBytes(filteredApps.sumOf { it.second })}",
                                            fontSize = 16.sp,
                                            color = palette.textMuted
                                        )
                                    }

                                    Row(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(palette.surfaceAlt)
                                            .padding(4.dp),
                                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                                    ) {
                                        SegmentedBtn("Всего", !backgroundOnly, palette) { backgroundOnly = false }
                                        SegmentedBtn("В фоне", backgroundOnly, palette) { backgroundOnly = true }
                                    }
                                }

                                LazyColumn(
                                    state = listState,
                                    modifier = Modifier.fillMaxSize(),
                                    verticalArrangement = Arrangement.spacedBy(12.dp)
                                ) {
                                    items(filteredApps, key = { "${it.first.uid}_${it.first.name}" }) { (app, value) ->
                                        val share = (value.toFloat() / sumList.toFloat()).coerceIn(0f, 1f)
                                        Row(
                                            modifier = Modifier.fillMaxWidth(),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(14.dp)
                                        ) {
                                            if (app.icon != null) {
                                                val bmp = remember(app.uid) { app.icon.toBitmap(84, 84).asImageBitmap() }
                                                Image(
                                                    bitmap = bmp,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(40.dp).clip(CircleShape)
                                                )
                                            } else {
                                                Box(
                                                    modifier = Modifier.size(40.dp).clip(CircleShape).background(palette.surfaceAlt),
                                                    contentAlignment = Alignment.Center
                                                ) {
                                                    Icon(Icons.Outlined.Apps, contentDescription = null, modifier = Modifier.size(22.dp), tint = palette.textMuted)
                                                }
                                            }

                                            Text(
                                                text = app.name,
                                                modifier = Modifier.width(235.dp),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                                fontSize = 18.sp,
                                                color = palette.textMain
                                            )

                                            LinearProgressIndicator(
                                                progress = { share },
                                                modifier = Modifier.weight(1f).height(10.dp).clip(CircleShape),
                                                color = palette.accentBlue,
                                                trackColor = palette.surfaceAlt
                                            )

                                            Text(
                                                text = "${(share * 100).toInt()}%",
                                                fontSize = 16.sp,
                                                color = palette.textMuted,
                                                modifier = Modifier.width(52.dp)
                                            )

                                            Text(
                                                text = formatBytes(value),
                                                fontSize = 18.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = palette.textMain,
                                                modifier = Modifier.width(114.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showHelp) {
        AlertDialog(
            onDismissRequest = { showHelp = false },
            confirmButton = {
                TextButton(onClick = { showHelp = false }) { Text("Понятно", fontSize = 17.sp) }
            },
            containerColor = palette.card,
            title = { Text("Как работает учёт ($APP_VERSION_TAG)", color = palette.textMain, fontSize = 23.sp) },
            text = {
                Text(
                    "Данные берутся из Android NetworkStatsManager с добавлением неучтённого остатка до общего итога устройства. Расхождение с оператором (например, 6.66 ГБ против 10 ГБ) всё равно возможно из-за биллингового цикла, VPN-туннеля и модемных потоков прошивки.",
                    color = palette.textMuted,
                    fontSize = 17.sp
                )
            }
        )
    }
}

@Composable
private fun SourceCard(
    title: String,
    valueText: String,
    selected: Boolean,
    palette: UiPalette,
    onClick: () -> Unit
) {
    val borderColor = if (selected) palette.accentBlue else palette.border
    val bg = if (selected) palette.accentBlueSoft else palette.card
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(bg)
            .border(1.5.dp, borderColor, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(16.dp)
    ) {
        Text(title, fontSize = 17.sp, color = palette.textMuted)
        Spacer(Modifier.height(6.dp))
        Text(valueText, fontSize = 26.sp, fontWeight = FontWeight.Bold, color = palette.textMain)
    }
}

@Composable
private fun SegmentedBtn(text: String, selected: Boolean, palette: UiPalette, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(11.dp))
            .background(if (selected) palette.card else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 20.dp, vertical = 10.dp)
    ) {
        Text(
            text = text,
            fontSize = 17.sp,
            color = if (selected) palette.textMain else palette.textMuted,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal
        )
    }
}

private fun hasUsageStatsPermission(context: Context): Boolean {
    val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
    val mode = appOps.unsafeCheckOpNoThrow(
        AppOpsManager.OPSTR_GET_USAGE_STATS,
        Process.myUid(),
        context.packageName
    )
    return mode == AppOpsManager.MODE_ALLOWED
}

private fun loadTrafficSnapshot(
    context: Context,
    netTab: NetTab,
    startMillis: Long,
    endMillis: Long
): TrafficSnapshot {
    val nsm = context.getSystemService(Context.NETWORK_STATS_SERVICE) as NetworkStatsManager
    val pm = context.packageManager

    fun querySum(type: Int): Pair<Long, Long> {
        return try {
            val bucket = nsm.querySummaryForDevice(type, null, startMillis, endMillis)
            (bucket?.rxBytes ?: 0L) to (bucket?.txBytes ?: 0L)
        } catch (_: Exception) {
            0L to 0L
        }
    }

    val (simRx, simTx) = querySum(ConnectivityManager.TYPE_MOBILE)
    val (wifiRx, wifiTx) = querySum(ConnectivityManager.TYPE_WIFI)

    val targetType = if (netTab == NetTab.SIM) ConnectivityManager.TYPE_MOBILE else ConnectivityManager.TYPE_WIFI
    val map = mutableMapOf<Int, AppUsageRow>()

    try {
        nsm.querySummary(targetType, null, startMillis, endMillis)?.use { stats ->
            val bucket = NetworkStats.Bucket()
            while (stats.hasNextBucket()) {
                stats.getNextBucket(bucket)
                val uid = bucket.uid
                val current = map[uid] ?: AppUsageRow(
                    uid = uid,
                    name = resolveName(pm, uid),
                    icon = resolveIcon(pm, uid),
                    rxTotal = 0L,
                    txTotal = 0L,
                    rxBg = 0L,
                    txBg = 0L
                )
                val isBg = bucket.state != NetworkStats.Bucket.STATE_FOREGROUND
                map[uid] = current.copy(
                    rxTotal = current.rxTotal + bucket.rxBytes,
                    txTotal = current.txTotal + bucket.txBytes,
                    rxBg = current.rxBg + if (isBg) bucket.rxBytes else 0L,
                    txBg = current.txBg + if (isBg) bucket.txBytes else 0L
                )
            }
        }
    } catch (_: Exception) {
    }

    val activeRx = if (netTab == NetTab.SIM) simRx else wifiRx
    val activeTx = if (netTab == NetTab.SIM) simTx else wifiTx
    val deviceTotal = activeRx + activeTx

    val appsList = map.values.toMutableList()
    val appsTotal = appsList.sumOf { it.total }
    val unaccounted = deviceTotal - appsTotal
    if (unaccounted > 0L) {
        appsList += AppUsageRow(
            uid = UID_UNACCOUNTED,
            name = "Прочий системный / неучтённый трафик",
            icon = null,
            rxTotal = unaccounted,
            txTotal = 0L,
            rxBg = unaccounted,
            txBg = 0L
        )
    }

    appsList.sortWith(
        compareByDescending<AppUsageRow> { it.total }
            .thenBy { it.uid }
            .thenBy { it.name }
    )

    return TrafficSnapshot(
        simTotal = simRx + simTx,
        wifiTotal = wifiRx + wifiTx,
        rxBytes = activeRx,
        txBytes = activeTx,
        apps = appsList,
        updatedAt = timeNow()
    )
}

private fun resolveName(pm: PackageManager, uid: Int): String = when (uid) {
    NetworkStats.Bucket.UID_REMOVED -> "Удалённые приложения"
    NetworkStats.Bucket.UID_TETHERING -> "Точка доступа / трансляция"
    1000 -> "Система Android"
    else -> {
        val pkgs = pm.getPackagesForUid(uid)
        if (!pkgs.isNullOrEmpty()) {
            try {
                pm.getApplicationLabel(pm.getApplicationInfo(pkgs[0], 0)).toString()
            } catch (_: Exception) {
                "Системный процесс $uid"
            }
        } else "Системный процесс $uid"
    }
}

private fun resolveIcon(pm: PackageManager, uid: Int): Drawable? {
    val pkgs = pm.getPackagesForUid(uid) ?: return null
    return try {
        pm.getApplicationIcon(pkgs[0])
    } catch (_: Exception) {
        null
    }
}

private fun computeRange(period: PeriodType, customStart: Long, customEnd: Long): Pair<Long, Long> {
    val now = System.currentTimeMillis()
    val cal = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    return when (period) {
        PeriodType.TODAY -> cal.timeInMillis to now
        PeriodType.DAYS_7 -> (now - 7L * 86_400_000L) to now
        PeriodType.DAYS_30 -> (now - 30L * 86_400_000L) to now
        PeriodType.DAYS_90 -> (now - 90L * 86_400_000L) to now
        PeriodType.FROM_1ST -> {
            cal.set(Calendar.DAY_OF_MONTH, 1)
            cal.timeInMillis to now
        }
        PeriodType.CUSTOM -> customStart to customEnd
    }
}

private fun pickDate(context: Context, initial: Long, onPicked: (Long) -> Unit) {
    val cal = Calendar.getInstance().apply { timeInMillis = initial }
    DatePickerDialog(
        context,
        { _, y, m, d ->
            val out = Calendar.getInstance().apply { set(y, m, d, 0, 0, 0) }
            onPicked(out.timeInMillis)
        },
        cal.get(Calendar.YEAR),
        cal.get(Calendar.MONTH),
        cal.get(Calendar.DAY_OF_MONTH)
    ).show()
}

private fun formatBytes(bytes: Long): String {
    if (bytes < 1024) return "$bytes Б"
    val kb = bytes / 1024.0
    if (kb < 1024) return String.format(Locale.US, "%.1f КБ", kb)
    val mb = kb / 1024.0
    if (mb < 1024) return String.format(Locale.US, "%.1f МБ", mb)
    val gb = mb / 1024.0
    return String.format(Locale.US, "%.2f ГБ", gb)
}

private fun formatDateShort(millis: Long): String =
    SimpleDateFormat("dd.MM", Locale.getDefault()).format(Date(millis))

private fun timeNow(): String =
    SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())
