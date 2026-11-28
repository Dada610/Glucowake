package app.glucowake

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder

data class Reading(val value: Int, val trend: String, val time: Long)

/** An error the Dexcom server reported (as opposed to a network failure). */
class DexcomException(val code: String, message: String) : IOException(message)

/**
 * Minimal client for the Dexcom Share service — the same service the Dexcom Follow app reads.
 * Uses the Sharer's (the CGM wearer's) Dexcom account.
 */
object DexcomShare {
    private val BASE = arrayOf(
        "https://share2.dexcom.com/ShareWebServices/Services/",
        "https://shareous1.dexcom.com/ShareWebServices/Services/",
        "https://share.dexcom.jp/ShareWebServices/Services/",
    )
    private val APP_ID = arrayOf(
        "d89443d2-327c-4a6f-89e5-496bbb0317db",
        "d89443d2-327c-4a6f-89e5-496bbb0317db",
        "d8665ade-9673-4e27-9ff6-92db4ce13d13",
    )
    private const val NULL_ID = "00000000-0000-0000-0000-000000000000"

    private fun post(url: String, body: JSONObject?): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.requestMethod = "POST"
            c.connectTimeout = 15_000
            c.readTimeout = 15_000
            c.setRequestProperty("Accept", "application/json")
            if (body != null) c.setRequestProperty("Content-Type", "application/json")
            c.doOutput = true
            val bytes = (body?.toString() ?: "").toByteArray(Charsets.UTF_8)
            c.setFixedLengthStreamingMode(bytes.size)
            c.outputStream.use { it.write(bytes) }

            val code = c.responseCode
            val stream = if (code in 200..299) c.inputStream else c.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            if (code !in 200..299) {
                var eCode = "HTTP$code"
                var msg = text.take(200)
                try {
                    val j = JSONObject(text)
                    eCode = j.optString("Code", eCode)
                    msg = j.optString("Message", msg)
                } catch (_: Exception) {
                }
                throw DexcomException(eCode, msg)
            }
            return text
        } finally {
            c.disconnect()
        }
    }

    private fun unquote(s: String) = s.trim().trim('"')

    /** Returns a session id. Throws DexcomException on bad credentials. */
    fun login(username: String, password: String, region: Int): String {
        val appId = APP_ID[region]
        val accountId = unquote(
            post(
                BASE[region] + "General/AuthenticatePublisherAccount",
                JSONObject()
                    .put("accountName", username)
                    .put("password", password)
                    .put("applicationId", appId)
            )
        )
        if (accountId.isEmpty() || accountId == NULL_ID)
            throw DexcomException("AccountNotFound", "Account not found")

        val sid = unquote(
            post(
                BASE[region] + "General/LoginPublisherAccountById",
                JSONObject()
                    .put("accountId", accountId)
                    .put("password", password)
                    .put("applicationId", appId)
            )
        )
        if (sid.isEmpty() || sid == NULL_ID)
            throw DexcomException("AccountPasswordInvalid", "Invalid password")
        return sid
    }

    /** Latest reading in the past 24h, or null if none. */
    fun latest(sessionId: String, region: Int): Reading? {
        val url = BASE[region] + "Publisher/ReadPublisherLatestGlucoseValues?sessionId=" +
            URLEncoder.encode(sessionId, "UTF-8") + "&minutes=1440&maxCount=1"
        val arr = JSONArray(post(url, null))
        if (arr.length() == 0) return null
        return parse(arr.getJSONObject(0))
    }

    fun parse(o: JSONObject): Reading? {
        val wt = o.optString("WT", o.optString("ST", ""))
        val ms = Regex("-?\\d+").find(wt)?.value?.toLongOrNull() ?: return null
        val value = o.optInt("Value", -1)
        if (value <= 0) return null
        return Reading(value, Trend.normalize(o.opt("Trend")), ms)
    }
}
