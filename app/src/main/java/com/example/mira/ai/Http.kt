package com.example.mira.ai

import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class ApiException(val code: Int, message: String) : IOException(message)

object Http {
    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS).readTimeout(90, TimeUnit.SECONDS)
        .writeTimeout(90, TimeUnit.SECONDS).build()
    val JSON = "application/json; charset=utf-8".toMediaType()

    fun json(body: String): RequestBody = body.toRequestBody(JSON)

    suspend fun await(request: Request): Response = suspendCancellableCoroutine { cont ->
        val call = client.newCall(request)
        cont.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) { if (cont.isActive) cont.resumeWithException(e) }
            override fun onResponse(call: Call, response: Response) {
                if (cont.isActive) cont.resume(response) else response.close()
            }
        })
    }

    /** Executes and returns the body text, throwing [ApiException] for HTTP errors. */
    suspend fun text(request: Request): String = await(request).use { r ->
        val body = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { r.body?.string().orEmpty() }
        if (!r.isSuccessful) throw ApiException(r.code, "HTTP ${r.code}: ${errorMessage(body)}")
        body
    }

    private fun errorMessage(body: String): String = runCatching {
        val o = org.json.JSONObject(body)
        o.optJSONObject("error")?.optString("message") ?: o.optString("message").ifEmpty { o.optString("msg") }.ifEmpty { body }
    }.getOrDefault(body).take(240)
}
