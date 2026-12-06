# HSReplay.net 전장 벤치마킹 — 2026-12-06

HSReplay.net(HearthSim, LLC)은 Hearthstone Deck Tracker(HDT) 업로드로 만든 하스스톤 최대 통계 사이트다.
전장 메뉴를 비로그인 브라우저로 모두 열고, 페이지가 부르는 API 를 캡처한 뒤 `tools/probe_endpoints.py` 로 다시 호출했다.
원본: `raw/hsreplay_pages.json`(페이지별 API·화면), `raw/probe_results.json`(group=`hsreplay`), `samples/hsreplay/`.

비교 대상으로 같은 날 확인한 Firestone(§6)을 옆에 둔다. 두 곳 모두 "PC 트래커가 올린 판"이 원천이라는 점이 같다.

## 1. 사이트 성격

| | HSReplay.net | Firestone |
|---|---|---|
| 운영 | HearthSim, LLC (HDT, Untapped.gg 와 같은 회사) | Zero to Heroes (1인 개발 중심) |
| 원천 | HDT(Windows/macOS) 업로드. "20M+ 플레이어, 2B+ 게임" 표기 | Overwolf 앱 업로드 |
| 표본 (확인) | 현재 패치 853,232판(전체), 상위 50% 355,892판 | 현재 패치 385,997판(전체) |
| 유료 | **Tier7**: 영웅 평균 등수·최고 조합·로비 맞춤 통계. 무료는 주 2회 체험 | Premium: 인게임 통계 무제한 등. 웹 메타 통계는 무료 |
| 웹 구조 | React SPA + `hsreplay.net/api/v1/...`, Cloudflare | Angular SPA + 정적 gzip JSON (`static.zerotoheroes.com`) |
| 한국어 | 웹 UI 한국어 전환 배너 있음 (데이터 이름은 영어) | UI·카드 이름 한국어 (`koKR`) |
| 시즌 표기 | "Season 15", 게임 버전 37.2.0 (2026-12-02) | "마지막 패치" |
| 약관 | **스크래핑·복제·재게시 명시적 금지** (서면 허락 필요) | 개인·비상업 이용만, 배포 금지. 단 공개 API 문서 있음 |

## 2. 메뉴별 확인 결과

| 메뉴 | 무료로 보이는 것 | 잠긴 것 | 부르는 API |
|---|---|---|---|
| **Heroes** `/battlegrounds/heroes/` | 영웅 118명, 등급(숫자), 영웅 능력 텍스트, **픽률**(7.1%~79.5%) | 평균 등수, 등수 분포, 최고 조합 ("Unlock with Tier7") | `heroes/free/`, `meta_periods/`, `compositions/`, `analytics/query/battlegrounds_data_volume_manifest/` |
| **Hero 상세** `/battlegrounds/heroes/{dbfId}/{slug}` | 픽률 45.9%(드레스타가스), **라운드별 전투 승률** | 평균 등수 `??`. 등수 분포는 15.5→9.5% 로 1%p씩 줄어드는 **자리표시 값** | `analytics/query/battlegrounds_combat_winrate_by_hero/` |
| **Comps** `/battlegrounds/comps/` | JeefHS(상위 플레이어) 작성 조합 13개, S/A/B 티어, 난이도, 핵심 하수인, 운영법 | — | `comp_guides/` |
| **Minions** `/battlegrounds/minions/` | 이번 시즌 선술집 풀 정확한 목록 ("last changed on December 1, 2026"), 등급·종족 필터 | — | `meta_periods/live/?game_type=BGT_BATTLEGROUNDS` |
| **Timewarp** `/battlegrounds/timewarp/` | 시간왜곡 카드 203장 픽률·판수, Minor/Major 상점, 크로넘 비용 필터 | — | `timewarped/free/` |
| **My Stats** `/battlegrounds/mine/` | — | 로그인 필요 (Battle.net 로그인 또는 비밀번호) | — |
| **Overlay** `/battlegrounds/overlay/` | HDT 다운로드 안내: Bob's Buddy(전투 1만 회 시뮬), 세션 요약(MMR 누적) | — | — |
| **Tier7** `/battlegrounds/tier7/` | 유료 기능 소개: 영웅 선택 통계(로비 종족 조합 보정), 1위 종족 통계 | — | — |
| **홈** `/battlegrounds/` | 메타 요약: 분석 게임 수, 유효 조합 13, 하수인 풀 250, 종족 파워 랭킹(S: 멀록·악마·언데드) | — | `comp_guides/`, `heroes/free/`, `meta_periods/live/`, `streams/battlegrounds/` |

## 3. API (확인, 비로그인)

| 엔드포인트 | 상태 | 크기 | 캐시 | 내용 |
|---|---|---|---|---|
| `/api/v1/battlegrounds/heroes/free/?BattlegroundsMMRPercentile=…&BattlegroundsTimeRange=…` | 200 | 6 KB | 없음 | `[{hero_dbf_id, pick_rate, armor}]` 118행. **평균 등수 없음** |
| `/analytics/query/battlegrounds_combat_winrate_by_hero/?…&hero_dbf_id=…` | 200 | 117 KB | 없음 | `hero_dbf_id` 를 줘도 **118명 전부**, 1~16라운드 `{combat_round, data_points, combat_winrate}` |
| `/api/v1/battlegrounds/timewarped/free/?…` | 200 | 20 KB | `no-cache, private` | 203장 `{timewarped_dbf_id, battlegrounds_tech_level, num_games_played, pick_rate}` |
| `/api/v1/battlegrounds/comp_guides/` | 200 | 14 KB | 없음 | 13개. `tier`, `tier_rank`, `difficulty`, `core_cards`, `addon_cards`, `how_to_play`, `when_to_commit`, `author_name` |
| `/api/v1/battlegrounds/compositions/?hl=en` | 200 | 1.5 KB | `max-age=600` | 조합 id ↔ 이름 46개 |
| `/api/v1/battlegrounds/meta_periods/` | 200 | 0.3 KB | `max-age=60` | 패치 구간. 37.2.0 = 시즌 15, 메카닉 `timewarp` / 37.0.3 = 시즌 14, `trinkets`·`dark_gifts` |
| `/api/v1/battlegrounds/meta_periods/live/?game_type=BGT_BATTLEGROUNDS` | 200 | 20 KB | `max-age=60` | **현재 선술집 풀 324장** (하수인 250 + 주문 74), 등급·종족, 활성 종족 10개 |
| `/api/v1/analytics/query/battlegrounds_data_volume_manifest/` | 200 | 0.7 KB | 없음 | MMR 구간별 판수와 최저 MMR (아래) |
| `/api/v1/streams/battlegrounds/` | 200 | 8 KB | `max-age=60` | 전장 방송 중인 Twitch 스트리머 18명 |
| `heroes/free/?…TOP_1_PERCENT&…LAST_3_DAYS` | **400** | | | `Invalid member LAST_3_DAYS` — 기간은 `LAST_7_DAYS`·`CURRENT_BATTLEGROUNDS_PATCH` 만 |
| `/analytics/query/battlegrounds_hero_stats/` (추정 경로) | 404 | | | 평균 등수 쿼리는 공개 경로로 찾지 못함 |

MMR 구간 (data volume manifest, 최근 7일):

| 구간 | 최저 MMR | 판수 |
|---|---:|---:|
| ALL | 27 | 1,255,390 |
| TOP_50_PERCENT | 1,790 | 533,250 |
| TOP_20_PERCENT | 3,662 | 275,346 |
| TOP_5_PERCENT | 5,863 | 72,305 |
| TOP_1_PERCENT | 8,971 | 18,720 |

같은 "상위 50%" 라도 HSReplay 는 1,790+, Firestone 은 2,759+ 다. 두 트래커의 사용자 모집단이 다르므로 수치를 섞으면 안 된다.

## 4. 발견한 사실 중 설계에 영향을 주는 것

1. **공식 카드 데이터는 "이번 시즌 풀"을 알려 주지 않는다.** 공식 프록시·HearthstoneJSON 의 풀 하수인은 279장인데
   HSReplay 현재 풀은 250장(등급별 21/34/45/55/53/30/12)이다. 공식 데이터는 풀에 들어갈 수 있는 전체 후보다.
   도감에 "이번 시즌 등장" 표시를 하려면 별도 근거가 필요하다(Firestone `card-stats` 의 등장 여부로 대체 가능한지 추후 확인).
2. **ID 체계**: HSReplay·공식은 숫자 dbfId, Firestone 은 문자열 카드 ID. HearthstoneJSON 하나로 양쪽을 잇는다.
3. **무료 공개 범위의 차이**: 평균 등수·등수 분포는 HSReplay 에서 유료, Firestone 에서 무료다.
   반대로 "라운드별 전투 승률"은 둘 다 있고(Firestone `combatWinrate`), "현재 풀 목록"은 HSReplay 만 깔끔하다.
4. **개인 전적**은 두 곳 모두 본인 로그인 + 트래커 업로드가 전제다. 남의 배틀태그로 조회하는 기능은 없다.
   → 롤체 전적앱의 "아무나 검색" 경험은 하스스톤에서 재현할 수 없다. 공식 리더보드 점수가 유일한 공개 신호다.

## 5. 판정

**데이터원에서 제외한다.** 이유:
- 약관이 "modify, copy, distribute, frame, reproduce, republish, download, **scrape**, display, post, transmit, or sell" 을 서면 허락 없이 금지한다 (hearthsim.net/legal/terms-of-service.html).
- 무료로 열린 수치(픽률·전투 승률)는 Firestone 이 더 풍부하게 준다.
- 핵심 수치(평균 등수)는 유료 잠금이다.

### HSReplay 에서 가져올 것 (UI·용어·구성만)

- **영웅 목록 카드**: 등급 / 영웅 / 픽률 / 평균 등수 / 등수 분포 막대 8칸 / 최고 조합. 한 줄에 큰 숫자 하나(평균 등수)와 보조 숫자 하나(픽률).
- **필터 줄**: "MMR 범위: 상위 50% (1,790+) · 기간: 최근 7일 · 게임 수" 를 목록 위에 항상 노출. 표본 크기와 기준을 숨기지 않는다.
- **영웅 상세의 라운드별 전투 승률 그래프** (1~16라운드). Firestone `combatWinrate` 로 같은 그래프를 그린다.
- **조합 가이드 형식**: 티어(S/A/B) · 난이도(쉬움/보통/어려움) · 핵심 하수인 3장 + 추가 하수인 · "언제 확정하나" · "어떻게 운영하나". 내용은 직접 쓰거나 허락받은 소스로 채운다.
- **"이번 시즌 하수인 풀" 화면**: 등급 버튼 7개 + 종족 필터. 마지막 변경일 표기.
- **세션 요약**(Overlay 기능): 오늘 몇 판, MMR 누적 변화. 우리 앱에서는 리더보드 점수 차이 또는 수동 기록으로 만든다.
- **홈 메타 요약 카드**: 분석 판수 · 패치 시작일 · 종족 파워 랭킹(S/A/B).

### 반면교사

- 등수 분포를 잠그면서 **가짜 분포(15.5→9.5% 등차)** 를 보여 준다. 우리는 값이 없으면 비워 두고 "데이터 없음" 이라고 쓴다.
- 영웅 목록에 평균 등수가 없으면 픽률만으로 정렬돼 "많이 고르는 영웅 = 좋은 영웅" 으로 오해하게 된다. 표본·기준과 함께 평균 등수를 기본 정렬로.
