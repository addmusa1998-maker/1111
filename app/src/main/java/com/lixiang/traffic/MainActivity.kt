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
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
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
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import java.text.SimpleDateFormat
import java.util.*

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

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            TrafficDashboardApp()
        }
    }
}

@Composable
fun TrafficDashboardApp() {
    val context = LocalContext.current
    var hasPermission by remember { mutableStateOf(hasUsageStatsPermission(context)) }
    var netTab by remember { mutableStateOf(NetTab.SIM) }
    var period by remember { mutableStateOf(PeriodType.DAYS_30) }
    var backgroundOnly by remember { mutableStateOf(false) }
    var showHelp by remember { mutableStateOf(false) }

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

    val bgTint = Color(0xFFF3F5F8)
    val cardWhite = Color.White
    val accentBlue = Color(0xFF2563EB)
    val ringGreen = Color(0xFF16A34A)

    Row(
        modifier = Modifier
            .fillMaxSize()
            .background(bgTint)
            .padding(14.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        // Левая панель
        Column(
            modifier = Modifier
                .width(210.dp)
                .fillMaxHeight()
                .clip(RoundedCornerShape(16.dp))
                .background(cardWhite)
                .padding(14.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "Мой трафик",
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    color = Color(0xFF0F172A)
                )

                SourceCard(
                    title = "SIM",
                    valueText = formatBytes(snapshot.simTotal),
                    selected = netTab == NetTab.SIM,
                    onClick = { netTab = NetTab.SIM }
                )

                SourceCard(
                    title = "Wi-Fi",
                    valueText = formatBytes(snapshot.wifiTotal),
                    selected = netTab == NetTab.WIFI,
                    onClick = { netTab = NetTab.WIFI }
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(
                    onClick = { showHelp = true },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Outlined.Info, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Справка")
                }
            }
        }

        // Правая основная область
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxHeight(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Верхняя панель периодов
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(cardWhite)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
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
                            label = { Text(item.title, fontSize = 12.sp) }
                        )
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Text(
                        text = "${formatDateShort(startMillis)} – ${formatDateShort(endMillis)} • ${snapshot.updatedAt}",
                        fontSize = 12.sp,
                        color = Color(0xFF64748B)
                    )
                    IconButton(onClick = {
                        hasPermission = hasUsageStatsPermission(context)
                        refreshTick++
                    }) {
                        Icon(Icons.Outlined.Refresh, contentDescription = "Обновить")
                    }
                }
            }

            if (!hasPermission) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(RoundedCornerShape(16.dp))
                        .background(cardWhite)
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            "Нужен доступ к статистике использования",
                            fontSize = 18.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            "Включите «Мой трафик» в разделе Доступ к данным об использовании или выдайте право через ADB.",
                            color = Color(0xFF475569)
                        )
                        Button(onClick = {
                            context.startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
                        }) {
                            Text("Открыть настройки")
                        }
                    }
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    // Центр: кольцо + входящий/исходящий
                    val activeTotal = if (netTab == NetTab.SIM) snapshot.simTotal else snapshot.wifiTotal
                    Column(
                        modifier = Modifier
                            .weight(0.42f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(16.dp))
                            .background(cardWhite)
                            .padding(18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text("Всего по ${if (netTab == NetTab.SIM) "SIM" else "Wi-Fi"}", color = Color(0xFF64748B))

                        Box(contentAlignment = Alignment.Center, modifier = Modifier.size(210.dp)) {
                            val rxRatio = if (activeTotal > 0) snapshot.rxBytes.toFloat() / activeTotal else 0.5f
                            Canvas(modifier = Modifier.fillMaxSize()) {
                                val stroke = 20.dp.toPx()
                                val inset = stroke / 2f
                                val arcSize = Size(size.width - stroke, size.height - stroke)
                                drawArc(
                                    color = accentBlue,
                                    startAngle = -90f,
                                    sweepAngle = 360f * rxRatio,
                                    useCenter = false,
                                    topLeft = Offset(inset, inset),
                                    size = arcSize,
                                    style = Stroke(width = stroke, cap = StrokeCap.Round)
                                )
                                drawArc(
                                    color = ringGreen,
                                    startAngle = -90f + 360f * rxRatio,
                                    sweepAngle = 360f * (1f - rxRatio),
                                    useCenter = false,
                                    topLeft = Offset(inset, inset),
                                    size = arcSize,
                                    style = Stroke(width = stroke, cap = StrokeCap.Round)
                                )
                            }
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("Итого", fontSize = 12.sp, color = Color(0xFF64748B))
                                Text(formatBytes(activeTotal), fontSize = 24.sp, fontWeight = FontWeight.Bold)
                            }
                        }

                        Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("↓ Получено", color = accentBlue)
                                Text(formatBytes(snapshot.rxBytes), fontWeight = FontWeight.SemiBold)
                            }
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("↑ Отправлено", color = ringGreen)
                                Text(formatBytes(snapshot.txBytes), fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }

                    // Правая часть: список приложений
                    val filteredApps = remember(snapshot.apps, backgroundOnly) {
                        snapshot.apps
                            .map { row ->
                                val value = if (backgroundOnly) row.bgTotal else row.total
                                row to value
                            }
                            .filter { it.second > 0L }
                            .sortedByDescending { it.second }
                    }
                    val sumList = filteredApps.sumOf { it.second }.coerceAtLeast(1L)

                    Column(
                        modifier = Modifier
                            .weight(0.58f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(16.dp))
                            .background(cardWhite)
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column {
                                Text("По приложениям", fontSize = 16.sp, fontWeight = FontWeight.Bold)
                                Text(
                                    "Сумма списка: ${formatBytes(filteredApps.sumOf { it.second })}",
                                    fontSize = 12.sp,
                                    color = Color(0xFF64748B)
                                )
                            }

                            Row(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(bgTint)
                                    .padding(3.dp)
                            ) {
                                SegmentedBtn("Всего", !backgroundOnly) { backgroundOnly = false }
                                SegmentedBtn("В фоне", backgroundOnly) { backgroundOnly = true }
                            }
                        }

                        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(filteredApps, key = { it.first.uid }) { (app, value) ->
                                val share = (value.toFloat() / sumList.toFloat()).coerceIn(0f, 1f)
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    if (app.icon != null) {
                                        val bmp = remember(app.uid) { app.icon.toBitmap(64, 64).asImageBitmap() }
                                        Image(
                                            bitmap = bmp,
                                            contentDescription = null,
                                            modifier = Modifier.size(28.dp).clip(CircleShape)
                                        )
                                    } else {
                                        Box(
                                            modifier = Modifier.size(28.dp).clip(CircleShape).background(bgTint),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Icon(Icons.Outlined.Apps, contentDescription = null, modifier = Modifier.size(16.dp))
                                        }
                                    }

                                    Text(
                                        text = app.name,
                                        modifier = Modifier.width(150.dp),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                        fontSize = 13.sp
                                    )

                                    LinearProgressIndicator(
                                        progress = { share },
                                        modifier = Modifier.weight(1f).height(6.dp).clip(CircleShape),
                                        color = accentBlue,
                                        trackColor = bgTint
                                    )

                                    Text(
                                        text = "${(share * 100).toInt()}%",
                                        fontSize = 12.sp,
                                        color = Color(0xFF64748B),
                                        modifier = Modifier.width(38.dp)
                                    )

                                    Text(
                                        text = formatBytes(value),
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.Medium,
                                        modifier = Modifier.width(82.dp)
                                    )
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
                TextButton(onClick = { showHelp = false }) { Text("Понятно") }
            },
            title = { Text("Как работает учёт") },
            text = {
                Text(
                    "Данные берутся из системного NetworkStatsManager. На части прошивок Li Auto разделение SIM/Wi-Fi и «В фоне» может отображаться с особенностями — сверьте цифры с тестом на машине."
                )
            }
        )
    }
}

@Composable
private fun SourceCard(title: String, valueText: String, selected: Boolean, onClick: () -> Unit) {
    val borderColor = if (selected) Color(0xFF2563EB) else Color(0xFFE2E8F0)
    val bg = if (selected) Color(0xFFEFF6FF) else Color.White
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(bg)
            .border(1.dp, borderColor, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(12.dp)
    ) {
        Text(title, fontSize = 13.sp, color = Color(0xFF475569))
        Spacer(Modifier.height(4.dp))
        Text(valueText, fontSize = 18.sp, fontWeight = FontWeight.Bold, color = Color(0xFF0F172A))
    }
}

@Composable
private fun SegmentedBtn(text: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(if (selected) Color.White else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Text(
            text = text,
            fontSize = 12.sp,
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
                val isBg = bucket.state == NetworkStats.Bucket.STATE_DEFAULT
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

    return TrafficSnapshot(
        simTotal = simRx + simTx,
        wifiTotal = wifiRx + wifiTx,
        rxBytes = activeRx,
        txBytes = activeTx,
        apps = map.values.sortedByDescending { it.total },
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
