package com.mero.data.sync

import com.mero.data.ShareLink
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

/** The share site no longer knows this device's session: logged out elsewhere, or the Mero ID was deleted. */
class LoggedOut : Exception("This device was logged out of the Mero ID")

class WrongPin(val left: Int?) : Exception("Wrong username or PIN")

class Locked(val retryAt: Long) : Exception("Too many wrong tries")

class UsernameTaken : Exception("That username is taken")

/** The day's sync allowance is used up; the rest goes tomorrow. */
class Quota(val retryAt: Long) : Exception("Copying continues tomorrow")

/** No Mero ID has that recovery code (a typo); nothing was created. */
class UnknownCode : Exception("No Mero ID has that recovery code")

class Gone : Exception("That code has expired or was already used")

data class Session(val id: Long, val name: String, val seen: Long, val current: Boolean)

data class Me(val username: String?, val sessions: List<Session>)

data class RemoteItem(val seq: Long, val blob: String)

data class ItemPage(val head: Long, val items: List<RemoteItem>)

data class OutItem(val slot: String, val op: String, val blob: String)

/** The Mero ID and library routes of the share site (docs/share-site/cloudflare/README.md). */
interface MeroIdApi {
    /** [existing]: log in to an account that must already exist (a typed recovery code) instead of making one. */
    suspend fun signUp(proof: String, sessionHash: String, name: String, existing: Boolean = false): Result<String?>
    suspend fun login(username: String, auth: String, sessionHash: String, name: String): Result<String>
    suspend fun setPin(proof: String, username: String, auth: String, wrapped: String): Result<Unit>
    suspend fun me(token: String): Result<Me>
    suspend fun logOut(token: String, sessionId: Long): Result<Unit>
    suspend fun logOutOthers(token: String): Result<Unit>
    suspend fun delete(token: String): Result<Unit>
    suspend fun items(token: String, since: Long): Result<ItemPage>
    suspend fun put(token: String, items: List<OutItem>): Result<Long>
    suspend fun loginRequest(token: String, code: String): Result<Pair<String, String>>
    suspend fun approve(token: String, code: String, sealed: String): Result<Unit>
}

object HttpMeroIdApi : MeroIdApi {
    private const val BASE = "https://${ShareLink.SHORT_HOST}"

    override suspend fun signUp(proof: String, sessionHash: String, name: String, existing: Boolean) = call {
        val body = JSONObject().put("proof", proof).put("session", sessionHash).put("name", name)
        if (existing) body.put("existing", true)
        val r = request("POST", "/api/id", null, body)
        JSONObject(r).let { if (it.isNull("username")) null else it.getString("username") }
    }

    override suspend fun login(username: String, auth: String, sessionHash: String, name: String) = call {
        val body = JSONObject().put("username", username).put("auth", auth).put("session", sessionHash).put("name", name)
        JSONObject(request("POST", "/api/id/login", null, body)).getString("wrapped")
    }

    override suspend fun setPin(proof: String, username: String, auth: String, wrapped: String) = call {
        request("POST", "/api/id/pin", null, JSONObject().put("proof", proof).put("username", username).put("auth", auth).put("wrapped", wrapped))
        Unit
    }

    override suspend fun me(token: String) = call {
        val o = JSONObject(request("GET", "/api/id", token, null))
        val s = o.getJSONArray("sessions")
        Me(
            if (o.isNull("username")) null else o.getString("username"),
            (0 until s.length()).map { s.getJSONObject(it) }.map {
                Session(it.getLong("id"), it.getString("name"), it.getLong("seen"), it.getBoolean("current"))
            },
        )
    }

    override suspend fun logOut(token: String, sessionId: Long) = call { request("DELETE", "/api/id/sessions/$sessionId", token, null); Unit }

    override suspend fun logOutOthers(token: String) = call { request("DELETE", "/api/id/sessions", token, null); Unit }

    override suspend fun delete(token: String) = call { request("DELETE", "/api/id", token, null); Unit }

    override suspend fun items(token: String, since: Long) = call {
        val o = JSONObject(request("GET", "/api/lib?since=$since", token, null))
        val a = o.getJSONArray("items")
        ItemPage(o.getLong("head"), (0 until a.length()).map { a.getJSONObject(it) }.map { RemoteItem(it.getLong("seq"), it.getString("blob")) })
    }

    override suspend fun put(token: String, items: List<OutItem>) = call {
        val a = JSONArray(items.map { JSONObject().put("slot", it.slot).put("op", it.op).put("blob", it.blob) })
        JSONObject(request("POST", "/api/lib", token, JSONObject().put("items", a))).getLong("head")
    }

    override suspend fun loginRequest(token: String, code: String) = call {
        JSONObject(request("GET", "/api/login/$code", token, null)).let { it.getString("name") to it.getString("pub") }
    }

    override suspend fun approve(token: String, code: String, sealed: String) = call {
        request("POST", "/api/login/$code/approve", token, JSONObject().put("sealed", sealed))
        Unit
    }

    private suspend fun <T> call(block: suspend () -> T): Result<T> = withContext(Dispatchers.IO) {
        try {
            Result.success(block())
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun request(method: String, path: String, token: String?, body: JSONObject?): String {
        val conn = (URL(BASE + path).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            requestMethod = method
            if (token != null) setRequestProperty("authorization", "Bearer $token")
            if (body != null) {
                doOutput = true
                setRequestProperty("content-type", "application/json")
            }
        }
        try {
            if (body != null) conn.outputStream.use { it.write(body.toString().toByteArray()) }
            val code = conn.responseCode
            val text = (if (code < 400) conn.inputStream else conn.errorStream)?.bufferedReader()?.readText().orEmpty()
            val err = runCatching { JSONObject(text) }.getOrNull()
            return when {
                code in 200..299 -> text
                code == 401 && err?.optString("error") == "unauthorised" -> throw LoggedOut()
                code == 401 -> throw WrongPin(if (err?.has("left") == true) err.getInt("left") else null)
                code == 409 -> throw UsernameTaken()
                code == 404 && err?.optString("error") == "unknown" -> throw UnknownCode()
                code == 404 -> throw Gone()
                code == 429 && err?.optString("error") == "locked" -> throw Locked(err.getLong("retryAt"))
                code == 429 && err?.optString("error") == "quota" -> throw Quota(err.getLong("retryAt"))
                code == 429 -> throw IOException("Mero's share site is busy; trying again later")
                else -> throw IOException("Share site said $code")
            }
        } finally {
            conn.disconnect()
        }
    }
}
