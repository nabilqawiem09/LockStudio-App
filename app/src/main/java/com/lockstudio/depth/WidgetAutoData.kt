package com.lockstudio.depth

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.os.Build
import android.os.SystemClock
import org.json.JSONObject
import java.net.URL
import kotlin.math.roundToInt

// [BARU] Optional automatic data using explicit one-time consent.
// No background location, no broad storage access and no fabricated measurements.
internal object WidgetAutoData {
    private const val REFRESH_MS=30*60*1000L
    private const val RETRY_MS=60*1000L
    private var lastLocationAttempt=-RETRY_MS
    private var lastWeatherAttempt=-RETRY_MS
    private var busy=false

    // [BARU] Explicit Allow All retries location immediately after a grant.
    fun refreshFromStudio(a:Activity,forceLocation:Boolean=false){
        val p=DepthStore.prefs(a)
        if(!p.getBoolean("smart_auto_weather",false)||!LockNotificationService.unlocked(a))return
        // Existing manually chosen coordinates retain precedence.
        if(coords(p)!=null){refreshSaved(a);return}
        if(a.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)!=PackageManager.PERMISSION_GRANTED)return
        val now=SystemClock.elapsedRealtime()
        if(!forceLocation&&now-lastLocationAttempt<RETRY_MS)return
        lastLocationAttempt=now
        val lm=a.getSystemService(LocationManager::class.java)
        fun use(loc:Location?){
            if(loc==null||a.isDestroyed||a.isFinishing||!LockNotificationService.unlocked(a))return
            if(a.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)!=PackageManager.PERMISSION_GRANTED)return
            val prefs=DepthStore.prefs(a)
            if(!prefs.getBoolean("smart_auto_weather",false)||coords(prefs)!=null)return
            val lat=(loc.latitude*10).roundToInt()/10.0
            val lon=(loc.longitude*10).roundToInt()/10.0
            prefs.edit().putString("smart_auto_weather_lat",lat.toString()).putString("smart_auto_weather_lon",lon.toString()).apply()
            refreshSaved(a)
        }
        // [BARU] Use the best available coarse provider, including fused on newer phones.
        val providers=listOf(LocationManager.NETWORK_PROVIDER,"fused",LocationManager.PASSIVE_PROVIDER)
        val last=providers.mapNotNull{provider->runCatching{lm.getLastKnownLocation(provider)}.getOrNull()}
            .filter{System.currentTimeMillis()-it.time in 0L..24*3600000L}.maxByOrNull{it.time}
        if(last!=null){use(last);return}
        if(Build.VERSION.SDK_INT>=30){
            val active=providers.filter{it!=LocationManager.PASSIVE_PROVIDER&&runCatching{lm.isProviderEnabled(it)}.getOrDefault(false)}
            for(provider in active)runCatching{lm.getCurrentLocation(provider,null,a.mainExecutor){use(it)}}
        }
    }

    private fun coords(p:SharedPreferences):Pair<Double,Double>?{
        val manualLat=p.getString("weather_lat","")?.toDoubleOrNull()
        val manualLon=p.getString("weather_lon","")?.toDoubleOrNull()
        if(manualLat!=null&&manualLon!=null&&manualLat in -90.0..90.0&&manualLon in -180.0..180.0)return manualLat to manualLon
        val lat=p.getString("smart_auto_weather_lat","")?.toDoubleOrNull()?:return null
        val lon=p.getString("smart_auto_weather_lon","")?.toDoubleOrNull()?:return null
        return if(lat in -90.0..90.0&&lon in -180.0..180.0)lat to lon else null
    }

    @Synchronized fun refreshSaved(c:Context){
        val app=c.applicationContext;val p=DepthStore.prefs(app)
        val manual=p.getString("weather_lat","")?.toDoubleOrNull()?.let{it in -90.0..90.0}==true&&p.getString("weather_lon","")?.toDoubleOrNull()?.let{it in -180.0..180.0}==true
        if(!manual&&!p.getBoolean("smart_auto_weather",false))return
        if(!manual&&app.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)!=PackageManager.PERMISSION_GRANTED)return
        val (lat,lon)=coords(p)?:return
        val now=System.currentTimeMillis()
        if(now-p.getLong("weather_cached_at",0L) in 0L until REFRESH_MS&&now-p.getLong("smart_forecast_at",0L) in 0L until REFRESH_MS&&now-p.getLong("ios_weather_at",0L) in 0L until REFRESH_MS&&p.getString("ios_weather_coords","")=="$lat,$lon"&&(!SmartWidgets.selected(app).contains("aqi")||now-p.getLong("ios_aqi_at",0L) in 0L until REFRESH_MS))return
        val elapsed=SystemClock.elapsedRealtime()
        if(busy||elapsed-lastWeatherAttempt<RETRY_MS)return
        busy=true;lastWeatherAttempt=elapsed
        Thread{
            try{
                val url="https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon&current=temperature_2m,weather_code,relative_humidity_2m,wind_speed_10m,apparent_temperature&daily=temperature_2m_max,temperature_2m_min,precipitation_probability_max,uv_index_max,sunrise,sunset&timezone=auto&forecast_days=1"
                val conn=URL(url).openConnection() as javax.net.ssl.HttpsURLConnection
                conn.connectTimeout=7000;conn.readTimeout=7000
                try{
                    val json=JSONObject(conn.inputStream.bufferedReader().use{it.readText()})
                    val current=json.getJSONObject("current")
                    val temp=current.getDouble("temperature_2m").toFloat()
                    val daily=json.getJSONObject("daily")
                    val high=daily.getJSONArray("temperature_2m_max").getDouble(0).toFloat()
                    val low=daily.getJSONArray("temperature_2m_min").getDouble(0).toFloat()
                    require(temp.isFinite()&&high.isFinite()&&low.isFinite())
                    if(coords(p)==(lat to lon)&&(manual||p.getBoolean("smart_auto_weather",false)&&app.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)==PackageManager.PERMISSION_GRANTED)){
                        val at=System.currentTimeMillis()
                        // [BARU] Only store actual returned values, never substituted dummy measurements.
                        val metrics=JSONObject()
                        for((key,field) in listOf("humidity" to "relative_humidity_2m","wind" to "wind_speed_10m","feels" to "apparent_temperature")){
                            val value=current.optDouble(field,Double.NaN);if(value.isFinite())metrics.put(key,value)
                        }
                        for((key,field) in listOf("rain" to "precipitation_probability_max","uv" to "uv_index_max")){
                            val value=daily.optJSONArray(field)?.optDouble(0,Double.NaN)?:Double.NaN
                            if(value.isFinite())metrics.put(key,value)
                        }
                        for(key in listOf("sunrise","sunset")){
                            val value=daily.optJSONArray(key)?.optString(0).orEmpty()
                            if(runCatching{java.time.LocalDateTime.parse(value)}.isSuccess)metrics.put(key,value)
                        }
                        p.edit().putString("ios_weather_values",metrics.toString()).putString("ios_weather_coords","$lat,$lon").putLong("ios_weather_at",at).apply()
                        p.edit().putFloat("weather_c",temp).putInt("weather_code",current.getInt("weather_code")).putLong("weather_cached_at",at)
                            .putFloat("smart_forecast_high",high).putFloat("smart_forecast_low",low).putLong("smart_forecast_at",at).apply()
                    }
                }finally{conn.disconnect()}
                // [BARU] Separate modeled AQI source; failure never invents a value.
                if(SmartWidgets.selected(app).contains("aqi")){
                    runCatching{
                        val air=URL("https://air-quality-api.open-meteo.com/v1/air-quality?latitude=$lat&longitude=$lon&current=us_aqi").openConnection() as javax.net.ssl.HttpsURLConnection
                        air.connectTimeout=7000;air.readTimeout=7000
                        try{
                            val j=JSONObject(air.inputStream.bufferedReader().use{it.readText()})
                            val aqi=j.getJSONObject("current").optDouble("us_aqi",Double.NaN)
                            if(aqi.isFinite()&&aqi>=0&&coords(p)==(lat to lon)&&(manual||p.getBoolean("smart_auto_weather",false)&&app.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION)==PackageManager.PERMISSION_GRANTED))
                                p.edit().putFloat("ios_aqi",aqi.toFloat()).putLong("ios_aqi_at",System.currentTimeMillis()).putString("ios_aqi_coords","$lat,$lon").apply()
                        }finally{air.disconnect()}
                    }
                }
            }catch(_:Exception){}finally{synchronized(this){busy=false}}
        }.start()
    }

    // [BARU] Actual weather values, scoped to saved coordinates and freshness.
    fun metric(c:Context,id:String):String?{
        val p=DepthStore.prefs(c)
        val (lat,lon)=coords(p)?:return null
        val now=System.currentTimeMillis()
        if(id=="aqi"){
            if(p.getString("ios_aqi_coords","")!="$lat,$lon"||now-p.getLong("ios_aqi_at",0L) !in 0L..3*3600000L)return null
            val n=p.getFloat("ios_aqi",Float.NaN)
            return if(n.isFinite())n.roundToInt().toString() else null
        }
        if(p.getString("ios_weather_coords","")!="$lat,$lon"||now-p.getLong("ios_weather_at",0L) !in 0L..3*3600000L)return null
        val j=runCatching{JSONObject(p.getString("ios_weather_values","{}")?:"{}")}.getOrNull()?:return null
        if(id in listOf("sunrise","sunset")){
            val t=runCatching{java.time.LocalDateTime.parse(j.optString(id))}.getOrNull()?:return null
            return t.format(java.time.format.DateTimeFormatter.ofPattern(if(android.text.format.DateFormat.is24HourFormat(c))"HH:mm" else "h:mm a",java.util.Locale.getDefault()))
        }
        val n=j.optDouble(id,Double.NaN);if(!n.isFinite())return null
        return when(id){
            "humidity","rain"->"${n.roundToInt()}%"
            "wind"->"${n.roundToInt()} km/h"
            "uv"->String.format(java.util.Locale.getDefault(),"%.1f",n)
            "feels"->"${(if(p.getBoolean("weather_f",false))n*1.8+32 else n).roundToInt()}°"
            else->null
        }
    }
    fun forecast(p:SharedPreferences):String?{
        if(System.currentTimeMillis()-p.getLong("smart_forecast_at",0L) !in 0L..3*3600000L)return null
        val high=p.getFloat("smart_forecast_high",Float.NaN);val low=p.getFloat("smart_forecast_low",Float.NaN)
        if(!high.isFinite()||!low.isFinite())return null
        val f=p.getBoolean("weather_f",false)
        fun display(c:Float)=if(f)(c*1.8f+32).roundToInt() else c.roundToInt()
        return "${display(low)}°–${display(high)}°"
    }
}
