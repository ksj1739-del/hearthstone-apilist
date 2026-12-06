package com.hsbg.tracker.net

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.GZIPInputStream

class HttpException(val code: Int, val url: String) : IOException("HTTP $code: $url")

/**
 * 모든 원격 호출의 입구.
 *
 * - UA 고정: 블리자드는 curl 기본 UA 에 403 을 준다(조사 문서 §2). 임의 UA 는 200.
 * - Accept-Encoding 을 직접 넣지 않는다. 그래야 HttpURLConnection 이 gzip 을 투명하게 풀어 준다.
 *   리더보드 한 페이지가 320 KB → 17 KB 로 줄어든다.
 * - Firestone 의 .gz.json 은 파일 자체가 gzip 인 경우도 있어 첫 두 바이트로 한 번 더 확인한다.
 * - 리더보드는 가끔 502 를 준다(실측). 429·5xx·네트워크 오류만 재시도한다.
 */
object Http {
    const val UA = "hs-bg-app/0.1 (Android; personal, non-commercial)"
    private val RETRY = setOf(429, 500, 502, 503, 504)

    suspend fun get(url: String, retries: Int = 3, timeoutMs: Int = 30_000): ByteArray = withContext(Dispatchers.IO) {
        var last: IOException? = null
        for (attempt in 0..retries) {
            try {
                val c = URL(url).openConnection() as HttpURLConnection
                c.connectTimeout = timeoutMs
                c.readTimeout = timeoutMs
                c.setRequestProperty("User-Agent", UA)
                c.setRequestProperty("Accept", "application/json,*/*")
                try {
                    val code = c.responseCode
                    if (code == 200) return@withContext gunzipIfNeeded(c.inputStream.use { it.readBytes() })
                    runCatching { c.errorStream?.close() }
                    val e = HttpException(code, url)
                    if (code !in RETRY) throw e
                    last = e
                } finally {
                    c.disconnect()
                }
            } catch (e: HttpException) {
                if (e.code !in RETRY) throw e
                last = e
            } catch (e: IOException) {
                last = e
            }
            if (attempt < retries) delay(1_500L * (attempt + 1))
        }
        throw last ?: IOException(url)
    }

    suspend fun getText(url: String, retries: Int = 3): String = get(url, retries).toString(Charsets.UTF_8)

    fun gunzipIfNeeded(b: ByteArray): ByteArray =
        if (b.size > 2 && b[0] == 0x1f.toByte() && b[1] == 0x8b.toByte()) {
            GZIPInputStream(ByteArrayInputStream(b)).use { it.readBytes() }
        } else b
}
