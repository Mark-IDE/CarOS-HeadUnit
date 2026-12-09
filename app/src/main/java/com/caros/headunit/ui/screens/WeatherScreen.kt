package com.caros.headunit.ui.screens

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.location.LocationManager
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.core.content.ContextCompat
import com.caros.headunit.data.Place
import com.caros.headunit.data.PlaceStore
import com.caros.headunit.ui.components.CarCard
import com.caros.headunit.ui.components.SectionTitle
import com.caros.headunit.ui.theme.CarColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

private data class WeatherData(
    val tempC: Double,
    val feelsC: Double,
    val humidity: Int,
    val windKmh: Double,
    val code: Int,
    val daily: List<DailyForecast>,
)

private data class DailyForecast(val date: String, val maxC: Double, val minC: Double, val code: Int)

private fun weatherText(code: Int): String = when (code) {
    0 -> "晴"
    1, 2 -> "多云"
    3 -> "阴"
    45, 48 -> "雾"
    51, 53, 55, 56, 57 -> "毛毛雨"
    61, 63, 65, 66, 67 -> "雨"
    71, 73, 75, 77 -> "雪"
    80, 81, 82 -> "阵雨"
    85, 86 -> "阵雪"
    95, 96, 99 -> "雷雨"
    else -> "未知"
}

/* ------------------------------ 网络 ------------------------------ */

private fun openJson(url: String): JSONObject? = runCatching {
    val conn = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 8000
        readTimeout = 8000
        requestMethod = "GET"
        setRequestProperty("User-Agent", "CarOS/1.0")
    }
    val body = conn.inputStream.bufferedReader().use { it.readText() }
    conn.disconnect()
    JSONObject(body)
}.getOrNull()

private suspend fun fetchWeather(place: Place): WeatherData? = withContext(Dispatchers.IO) {
    val url = "https://api.open-meteo.com/v1/forecast?latitude=${place.lat}&longitude=${place.lon}" +
        "&current=temperature_2m,apparent_temperature,relative_humidity_2m,wind_speed_10m,weather_code" +
        "&daily=weather_code,temperature_2m_max,temperature_2m_min&timezone=Asia%2FShanghai&forecast_days=7"
    val root = openJson(url) ?: return@withContext null
    runCatching {
        val cur = root.getJSONObject("current")
        val daily = root.getJSONObject("daily")
        val times = daily.getJSONArray("time")
        val maxs = daily.getJSONArray("temperature_2m_max")
        val mins = daily.getJSONArray("temperature_2m_min")
        val codes = daily.getJSONArray("weather_code")
        val list = (0 until times.length()).map { i ->
            DailyForecast(
                date = times.getString(i),
                maxC = maxs.getDouble(i),
                minC = mins.getDouble(i),
                code = codes.getInt(i),
            )
        }
        WeatherData(
            tempC = cur.getDouble("temperature_2m"),
            feelsC = cur.getDouble("apparent_temperature"),
            humidity = cur.getInt("relative_humidity_2m"),
            windKmh = cur.getDouble("wind_speed_10m"),
            code = cur.getInt("weather_code"),
            daily = list,
        )
    }.getOrNull()
}

/** Open-Meteo 城市检索（免费、无需密钥）。 */
private suspend fun geocode(query: String): List<Place> = withContext(Dispatchers.IO) {
    val q = query.trim()
    if (q.isEmpty()) return@withContext emptyList()
    val url = "https://geocoding-api.open-meteo.com/v1/search?name=${URLEncoder.encode(q, "UTF-8")}" +
        "&count=8&language=zh&format=json"
    val root = openJson(url) ?: return@withContext emptyList()
    runCatching {
        val arr = root.optJSONArray("results") ?: return@runCatching emptyList<Place>()
        (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val name = o.optString("name")
            if (name.isEmpty()) return@mapNotNull null
            Place(
                name = name,
                lat = o.optDouble("latitude"),
                lon = o.optDouble("longitude"),
                region = o.optString("admin1").ifEmpty { o.optString("country") },
            )
        }
    }.getOrDefault(emptyList())
}

/** 取最近一次已知定位（车机通常有 GPS / 网络定位）。 */
private fun lastKnownPlace(ctx: Context): Place? {
    val fine = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    val coarse = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    if (!fine && !coarse) return null
    val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null
    val candidates = listOf(
        LocationManager.GPS_PROVIDER,
        LocationManager.NETWORK_PROVIDER,
        LocationManager.PASSIVE_PROVIDER,
    ).mapNotNull { runCatching { lm.getLastKnownLocation(it) }.getOrNull() }
    val best = candidates.maxByOrNull { it.time } ?: return null
    return Place("当前位置", best.latitude, best.longitude, "GPS")
}

/* ------------------------------ 界面 ------------------------------ */

@Composable
fun WeatherScreen(modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    var places by remember { mutableStateOf(PlaceStore.load(ctx)) }
    var selectedName by remember { mutableStateOf(PlaceStore.loadSelected(ctx)) }
    var showAdd by remember { mutableStateOf(false) }

    val selectedIndex = places.indexOfFirst { it.name == selectedName }.let { if (it in places.indices) it else 0 }
    val selectedPlace = places.getOrNull(selectedIndex) ?: PlaceStore.DEFAULTS.first()

    var data by remember { mutableStateOf<WeatherData?>(null) }
    var loading by remember { mutableStateOf(true) }
    var error by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(selectedPlace) {
        loading = true
        error = null
        val result = fetchWeather(selectedPlace)
        if (result == null) error = "网络请求失败，请检查车机联网" else data = result
        loading = false
    }

    Column(
        modifier.fillMaxSize().padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // 顶部：标题 + 操作
        Row(
            Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            SectionTitle("天气", compact = true, trailing = "Open-Meteo 实时")
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                RoundIconButton(Icons.Filled.MyLocation) {
                    lastKnownPlace(ctx)?.let { p ->
                        val list = places.toMutableList()
                        list.add(0, p)
                        places = list
                        selectedName = p.name
                        PlaceStore.save(ctx, list)
                        PlaceStore.saveSelected(ctx, p.name)
                    }
                }
                RoundIconButton(Icons.Filled.Add) { showAdd = true }
            }
        }

        // 地点 chips（带删除）
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(places, key = { "${it.name}${it.lat}" }) { p ->
                val active = p.name == selectedPlace.name
                Row(
                    Modifier
                        .clip(CircleShape)
                        .background(if (active) CarColors.Accent else CarColors.SurfaceHigh)
                        .clickable {
                            selectedName = p.name
                            PlaceStore.saveSelected(ctx, p.name)
                        }
                        .padding(start = 14.dp, end = if (places.size > 1) 6.dp else 14.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        p.name,
                        color = if (active) Color(0xFF00141A) else CarColors.TextSecondary,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    if (places.size > 1) {
                        Box(
                            Modifier.size(16.dp).clip(CircleShape)
                                .background(if (active) Color(0x22000000) else Color(0x22FFFFFF))
                                .clickable {
                                    val list = places.toMutableList().also { it.removeAll { x -> x.sameAs(p) } }
                                    if (list.isNotEmpty()) {
                                        places = list
                                        if (selectedPlace.name == p.name) selectedName = list.first().name
                                        PlaceStore.save(ctx, list)
                                        PlaceStore.saveSelected(ctx, selectedName)
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                Icons.Filled.Close,
                                "删除",
                                tint = if (active) Color(0xFF00141A) else CarColors.TextSecondary,
                                modifier = Modifier.size(11.dp),
                            )
                        }
                    }
                }
            }
        }

        when {
            loading -> Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                CircularProgressIndicator(color = CarColors.Accent, modifier = Modifier.size(30.dp))
            }
            error != null -> Box(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                Text(error!!, color = CarColors.Danger, fontSize = 12.sp)
            }
            data != null -> {
                val w = data!!
                Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CarCard(Modifier.weight(1f).fillMaxSize(), padding = 14) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                selectedPlace.region.ifEmpty { selectedPlace.name },
                                color = CarColors.TextSecondary,
                                fontSize = 11.sp,
                                maxLines = 1,
                            )
                            Row(verticalAlignment = Alignment.Bottom) {
                                Text("%.0f".format(w.tempC), color = CarColors.TextPrimary, fontSize = 56.sp, fontWeight = FontWeight.Bold)
                                Text("°C", color = CarColors.Accent, fontSize = 16.sp, modifier = Modifier.padding(bottom = 10.dp, start = 3.dp))
                            }
                            Text(weatherText(w.code), color = CarColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            Text(
                                "体感 %.0f°C · 湿度 %d%% · 风 %.0f km/h".format(w.feelsC, w.humidity, w.windKmh),
                                color = CarColors.TextSecondary,
                                fontSize = 10.5.sp,
                            )
                        }
                    }
                    CarCard(Modifier.weight(1f).fillMaxSize(), padding = 14) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text("未来 7 天", color = CarColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            w.daily.forEach { d ->
                                Row(
                                    Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(d.date.substring(5), color = CarColors.TextSecondary, fontSize = 10.5.sp)
                                    Text(weatherText(d.code), color = CarColors.TextPrimary, fontSize = 10.5.sp)
                                    Text("%.0f° / %.0f°".format(d.maxC, d.minC), color = CarColors.TextSecondary, fontSize = 10.5.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showAdd) {
        AddPlaceDialog(
            onDismiss = { showAdd = false },
            onPick = { p ->
                if (places.none { it.sameAs(p) }) {
                    val list = places + p
                    places = list
                    PlaceStore.save(ctx, list)
                }
                selectedName = p.name
                PlaceStore.saveSelected(ctx, p.name)
                showAdd = false
            },
        )
    }
}

@Composable
private fun RoundIconButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
) {
    Box(
        Modifier.size(30.dp).clip(CircleShape).background(CarColors.Surface).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, null, tint = CarColors.Accent, modifier = Modifier.size(16.dp))
    }
}

@OptIn(ExperimentalComposeUiApi::class)
@Composable
private fun AddPlaceDialog(
    onDismiss: () -> Unit,
    onPick: (Place) -> Unit,
) {
    var keyword by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<Place>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var searched by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val keyboard = LocalSoftwareKeyboardController.current

    fun doSearch() {
        if (keyword.isBlank()) return
        keyboard?.hide()
        searching = true
        scope.launch {
            results = geocode(keyword)
            searched = true
            searching = false
        }
    }

    Dialog(onDismissRequest = onDismiss) {
        Column(
            Modifier
                .clip(RoundedCornerShape(18.dp))
                .background(CarColors.Surface)
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("添加地点", color = CarColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text("输入城市名搜索，例如「成都」「Tokyo」", color = CarColors.TextTertiary, fontSize = 10.5.sp)

            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(CarColors.SurfaceHigh)
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(Icons.Filled.Search, null, tint = CarColors.TextTertiary, modifier = Modifier.size(16.dp))
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (keyword.isEmpty()) {
                        Text("城市名称", color = CarColors.TextTertiary, fontSize = 12.sp)
                    }
                    BasicTextField(
                        value = keyword,
                        onValueChange = { keyword = it },
                        singleLine = true,
                        textStyle = TextStyle(color = CarColors.TextPrimary, fontSize = 12.5.sp),
                        cursorBrush = SolidColor(CarColors.Accent),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Box(
                    Modifier
                        .clip(CircleShape)
                        .background(if (keyword.isBlank()) CarColors.SurfaceElevated else CarColors.Accent)
                        .clickable { doSearch() }
                        .padding(horizontal = 12.dp, vertical = 4.dp),
                ) {
                    Text(
                        "搜索",
                        color = if (keyword.isBlank()) CarColors.TextTertiary else Color(0xFF00141A),
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            when {
                searching -> Box(Modifier.fillMaxWidth().heightIn(min = 70.dp), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = CarColors.Accent, modifier = Modifier.size(24.dp))
                }
                searched && results.isEmpty() -> Text("没有找到匹配的城市，换个写法试试", color = CarColors.TextTertiary, fontSize = 11.sp)
                else -> LazyColumn(
                    Modifier.fillMaxWidth().heightIn(max = 210.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(results) { p ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(9.dp))
                                .background(CarColors.SurfaceHigh)
                                .clickable { onPick(p) }
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(p.name, color = CarColors.TextPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.Medium)
                            Text(p.region, color = CarColors.TextTertiary, fontSize = 10.sp, maxLines = 1)
                            Icon(Icons.Filled.Add, null, tint = CarColors.Accent, modifier = Modifier.size(15.dp))
                        }
                    }
                }
            }

            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                Box(
                    Modifier
                        .clip(CircleShape)
                        .background(CarColors.SurfaceHigh)
                        .clickable(onClick = onDismiss)
                        .padding(horizontal = 16.dp, vertical = 7.dp),
                ) { Text("关闭", color = CarColors.TextSecondary, fontSize = 11.5.sp) }
            }
        }
    }
}
