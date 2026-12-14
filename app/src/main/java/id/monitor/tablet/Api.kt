package id.monitor.tablet

import android.content.Context
import android.location.Location
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Headers
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

object Api {
    private const val BASE = "https://ydbfopzfmabrdlmgxzpc.supabase.co"
    private const val KEY = "sb_secret_4fM01pTk03uFXKcYyYDPug_5Bw-pqJI"

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    private fun headers() = Headers.Builder()
        .add("apikey", KEY)
        .add("Authorization", "Bearer $KEY")
        .add("Content-Type", "application/json")
        .build()

    suspend fun register(name: String): String? = withContext(Dispatchers.IO) {
        val body = buildJsonObject { put("name", name) }
            .toString()
            .toRequestBody("application/json".toMediaType())
        val req = Request.Builder()
            .url("$BASE/rest/v1/devices?select=id")
            .post(body)
            .headers(headers())
            .addHeader("Prefer", "return=representation")
            .build()

        runCatching {
            client.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return@use null
                val arr = Json.parseToJsonElement(res.body?.string() ?: "")
                    .jsonArray
                arr.firstOrNull()?.jsonObject?.get("id")?.jsonPrimitive?.content
            }
        }.getOrNull()
    }

    suspend fun postLocation(ctx: Context, loc: Location, deviceId: String) =
        withContext(Dispatchers.IO) {
            val o = buildJsonObject {
                put("device_id", deviceId)
                put("lat", loc.latitude)
                put("lon", loc.longitude)
                put("accuracy", loc.accuracy.toDouble())
                put("battery", Store.battery(ctx))
            }
            val req = Request.Builder()
                .url("$BASE/rest/v1/locations")
                .post(o.toString().toRequestBody("application/json".toMediaType()))
                .headers(headers())
                .build()
            runCatching { client.newCall(req).execute().close() }
        }

    suspend fun uploadPhoto(bytes: ByteArray, deviceId: String): Boolean =
        withContext(Dispatchers.IO) {
            val path = "${System.currentTimeMillis()}.jpg"
            val up = Request.Builder()
                .url("$BASE/storage/v1/object/photos/$path")
                .post(bytes.toRequestBody("image/jpeg".toMediaType()))
                .addHeader("apikey", KEY)
                .addHeader("Authorization", "Bearer $KEY")
                .build()

            val ok = runCatching {
                client.newCall(up).execute().use { it.isSuccessful }
            }.getOrDefault(false)
            if (!ok) return@withContext false

            val row = buildJsonObject {
                put("device_id", deviceId)
                put("storage_path", path)
            }.toString()
            val req = Request.Builder()
                .url("$BASE/rest/v1/photos")
                .post(row.toRequestBody("application/json".toMediaType()))
                .headers(headers())
                .build()
            runCatching { client.newCall(req).execute().close() }
            true
        }
}
