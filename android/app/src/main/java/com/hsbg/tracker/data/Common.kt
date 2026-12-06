package com.hsbg.tracker.data

import kotlinx.serialization.json.Json
import java.io.File

val AppJson = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    encodeDefaults = true
    coerceInputValues = true
}

/** 임시 파일에 쓰고 교체한다. 쓰는 도중 앱이 죽어도 기존 파일이 깨지지 않는다. */
fun File.writeAtomic(bytes: ByteArray) {
    parentFile?.mkdirs()
    val tmp = File(parentFile, "$name.tmp")
    tmp.writeBytes(bytes)
    if (!tmp.renameTo(this)) {
        delete()
        tmp.renameTo(this)
    }
}

fun File.writeAtomic(text: String) = writeAtomic(text.toByteArray(Charsets.UTF_8))

fun nowSec(): Long = System.currentTimeMillis() / 1000

/** 한글 초성 검색. "ㄱㅅ" 로 "겐지" 같은 이름을 찾는다. 일반 부분 일치도 함께 본다. */
object Hangul {
    private val CHO = charArrayOf(
        'ㄱ', 'ㄲ', 'ㄴ', 'ㄷ', 'ㄸ', 'ㄹ', 'ㅁ', 'ㅂ', 'ㅃ', 'ㅅ', 'ㅆ', 'ㅇ', 'ㅈ', 'ㅉ', 'ㅊ', 'ㅋ', 'ㅌ', 'ㅍ', 'ㅎ',
    )

    fun initials(s: String): String = buildString(s.length) {
        for (c in s) {
            if (c in '가'..'힣') append(CHO[(c - '가') / 588]) else append(c.lowercaseChar())
        }
    }

    private fun isAllInitials(q: String) = q.isNotEmpty() && q.all { it in CHO }

    /** 글자·숫자만 남긴다. "A. F. 케이" 를 "af" 로, "밴드 매니저" 를 "밴드매" 로 찾도록. */
    fun normalize(s: String) = s.lowercase().filter { it.isLetterOrDigit() }

    /** [query] 가 [target] 에 맞는지. 공백·기호·대소문자 무시, 초성만 입력하면 초성 비교. */
    fun matches(target: String, query: String): Boolean {
        val q = normalize(query)
        if (q.isEmpty()) return true
        val t = normalize(target)
        if (t.contains(q)) return true
        return isAllInitials(q) && initials(t).contains(q)
    }
}
