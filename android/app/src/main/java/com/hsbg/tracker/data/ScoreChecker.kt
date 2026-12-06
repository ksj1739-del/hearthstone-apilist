package com.hsbg.tracker.data

import android.content.Context
import android.net.ConnectivityManager
import com.hsbg.tracker.work.Notifier
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class ScoreChange(val player: TrackedPlayer, val before: Int?, val after: Int, val rank: Int, val match: MatchEntry?)

data class CheckSummary(
    val checked: Int,
    val changes: List<ScoreChange>,
    val notFound: List<TrackedPlayer>,
    val errors: List<String>,
    val pagesFetched: Int,
) {
    val message: String
        get() = buildString {
            if (changes.isEmpty() && errors.isEmpty()) append("변화 없음") else if (changes.isNotEmpty()) {
                append(changes.joinToString { c -> "${c.player.name} ${signed(c.after - (c.before ?: c.after))}" })
            }
            if (errors.isNotEmpty()) { if (isNotEmpty()) append(" · "); append("오류: ${errors.first()}") }
        }
}

fun signed(v: Int) = if (v > 0) "+$v" else v.toString()

/**
 * 추적 중인 사람들의 점수를 확인한다. 주기 작업·실시간 감지·당겨서 새로고침이 모두 이것을 부른다.
 *
 * 내 점수가 바뀌면 판 기록(auto)을 하나 만들고 알림을 띄운다.
 * 같은 이름이 여러 명일 수 있어 직전 점수와 가장 가까운 줄을 같은 사람으로 본다(Locator.pick).
 */
object ScoreChecker {
    private val running = Mutex()

    fun isUnmetered(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        return !cm.isActiveNetworkMetered
    }

    suspend fun check(
        context: Context,
        onlyMe: Boolean = false,
        manual: Boolean = false,
        only: List<String>? = null,
    ): CheckSummary = running.withLock {
        val store = TrackStore.get(context)
        val matches = MatchStore.get(context)
        val prefs = AppPrefs.get(context)
        val allowFull = manual || prefs.fullScanOnMetered || isUnmetered(context)
        val targets = store.players.value.filter { (!onlyMe || it.isMe) && (only == null || it.id in only) }
        val cache = PageCache()
        val changes = mutableListOf<ScoreChange>()
        val missing = mutableListOf<TrackedPlayer>()
        val errors = mutableListOf<String>()

        // PC 연동이 켜져 있으면 판 기록부터 받는다 (점수 변화를 그 판에 붙이려고).
        if (PcSync.enabled(context)) PcSync.sync(context)
        // 나를 먼저 확인한다. 즐겨찾기는 같은 페이지 캐시를 재사용한다.
        for (p in targets.sortedByDescending { it.isMe }) {
            // 리더보드 밖이고 PC(HDT) MMR 이 컷보다 한참 낮으면 찾아봐야 없다. 매번 전체(최대 3 MB)를 받지 않는다.
            if (p.isMe && !p.onBoard && p.seasonId != 0) {
                val mmr = matches.entries.value.filter { it.playerId == p.id && it.after != null }.maxByOrNull { it.time }?.after
                val cutoff = LeaderboardRepository.get(context).cached(p.boardKey)?.cutoff
                if (mmr != null && cutoff != null && mmr < cutoff - 300) {
                    store.upsert(p.copy(checkedAt = nowSec()))
                    missing += p
                    continue
                }
            }
            val r = runCatching {
                Locator.locate(context, p.boardKey, p.name, p.rank, p.rating, p.seasonId, cache, allowFull)
            }
            val res = r.getOrNull()
            if (res == null) {
                errors += (r.exceptionOrNull()?.message ?: "알 수 없는 오류")
                continue
            }
            val now = nowSec()
            when (res) {
                is LocateResult.Found -> {
                    val newSeason = p.seasonId != 0 && res.seasonId != p.seasonId
                    val before = if (newSeason) null else p.rating
                    val changed = before != res.row.rating || newSeason || p.seasonId == 0
                    var entry: MatchEntry? = null
                    if (changed) {
                        store.appendHistory(p.id, Sample(now, res.row.rank, res.row.rating, res.seasonId))
                        if (p.isMe && before != null && before != res.row.rating) {
                            // PC 로그로 이미 들어온 판(점수 없음)이 있으면 거기에 점수를 붙인다.
                            val pcGame = matches.entries.value
                                .filter { it.pcId != null && it.playerId == p.id && it.delta == null && now - it.time <= PcSync.PAIR_AFTER_SEC }
                                .maxByOrNull { it.time }
                            if (pcGame != null) {
                                entry = pcGame.copy(before = before, after = res.row.rating, season = res.seasonId)
                                matches.update(entry)
                            } else {
                                entry = MatchEntry(
                                    playerId = p.id, board = p.board, time = now, before = before, after = res.row.rating,
                                    auto = true, season = res.seasonId,
                                )
                                matches.add(entry)
                            }
                        }
                        if (before != null && before != res.row.rating) {
                            changes += ScoreChange(p, before, res.row.rating, res.row.rank, entry)
                        }
                    }
                    store.upsert(
                        p.copy(
                            seasonId = res.seasonId, season = res.season ?: p.season,
                            rank = res.row.rank, rating = res.row.rating, onBoard = true,
                            seasonHigh = if (newSeason) res.row.rating else maxOf(p.seasonHigh ?: 0, res.row.rating),
                            checkedAt = now, changedAt = if (changed) now else p.changedAt,
                        ),
                    )
                }
                is LocateResult.NotFound -> {
                    missing += p
                    val newSeason = p.seasonId != 0 && res.seasonId != p.seasonId
                    store.upsert(
                        p.copy(
                            seasonId = res.seasonId, season = res.season ?: p.season, onBoard = false, checkedAt = now,
                            rank = if (newSeason) null else p.rank, rating = if (newSeason) null else p.rating,
                            seasonHigh = if (newSeason) null else p.seasonHigh,
                        ),
                    )
                }
            }
        }
        val summary = CheckSummary(targets.size, changes, missing, errors, cache.fetched)
        prefs.lastCheckAt = nowSec()
        prefs.lastCheckMessage = summary.message
        if (prefs.notifyScore) {
            changes.filter { it.player.isMe || prefs.notifyFavorites }.forEach { Notifier.scoreChanged(context, it) }
        }
        summary
    }
}
