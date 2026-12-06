# 하스스톤 전장 데이터 소스 조사 — 2026-12-06

"배틀태그를 등록해 두면 전장 정보를 알려 주는 앱"(롤체 전적앱의 하스스톤 전장판)을 만들기 위해
쓸 수 있는 데이터 소스를 전부 확인한 기록이다.

- 기준 시점: **전장 시즌 15** (리더보드 API `seasonId=20`), 패치 **37.2.0** (2026-12-01~02 시작)
- 원본 결과: `raw/probe_results.json` (스크립트 실측), `raw/hsreplay_pages.json`, `raw/firestone_web_calls.json` (브라우저 캡처)
- 응답 샘플: `samples/` (목록은 `samples/MANIFEST.md`)
- HSReplay 벤치마킹은 따로 정리했다: [hsreplay-benchmark.md](hsreplay-benchmark.md)

> 공식 Game Data API를 빼면 전부 비공개 엔드포인트다. 다시 쓸 때는
> `python tools/probe_endpoints.py docs/research/<날짜>` 로 다시 확인하라.
> 이 문서에서 **확인**은 직접 호출해 본 것, **추정**은 호출하지 않았거나 간접 근거만 있는 것이다.

## 방법

1. 블리자드 개발자 포털 문서(Game Data API, 가이드 4종, OAuth API)를 브라우저로 열람
2. 하스스톤 공식 사이트, Firestone 웹, HSReplay 웹을 비로그인 브라우저로 열고 데이터 요청을 캡처
3. 캡처한 엔드포인트와 변형 경로를 `tools/probe_endpoints.py` 로 호출 (지연 0.25초, 브라우저 UA)
4. 공식 리더보드는 지난 시즌(AP 시즌19) 200페이지를 끝까지 받아 상한·이름 충돌·속도를 측정
5. 각 사이트 이용약관에서 수집·재배포 조항 확인

---

## 한눈에 보기

| 소스 | 무엇을 주나 | 인증 | 개인(배틀태그) 데이터 | 약관 | 판정 |
|---|---|---|---|---|---|
| 블리자드 Game Data API (`{region}.api.blizzard.com`) | 카드·메타데이터. 전장 카드 검색(`gameMode=battlegrounds`) | OAuth 토큰 필수 | 없음 | 블리자드 개발자 약관 | **카드 메타데이터 보조** |
| 공식 사이트 카드 프록시 (`hearthstone.blizzard.com/{locale}/api/cards`) | 같은 카드 데이터 + 전장 전용 필터 (`bgCardType`, `bgGameMode`) | 없음 (curl 기본 UA만 403) | 없음 | 공개 사이트 내부 API (회색지대) | **카드 도감 기준** |
| 공식 리더보드 (`hearthstone.blizzard.com/{locale}/api/community/leaderboardsData`) | 순위·닉네임·점수. 1인/듀오, AP/EU/US, 과거 시즌 | 없음 | **있음 (리더보드에 오른 사람만, `#1234` 없음)** | 공개 사이트 내부 API | **프로필의 유일한 공식 원천** |
| Battle.net OAuth (`oauth.battle.net`) | 로그인한 사용자 기본 정보 | 앱 등록 + client secret | 본인 배틀태그 (추정) | 블리자드 개발자 약관 | 본인 확인용 (2단계) |
| HearthstoneJSON (`api.hearthstonejson.com`) | 전체 카드 DB (koKR 포함), 이미지 CDN | 없음 | 없음 | 사이트 CC0, 데이터 © Blizzard | **ID 매핑·이미지 보조** |
| Firestone (`static.zerotoheroes.com`) | 영웅·카드·조합·어둠의 선물·선술집 타이밍 통계. MMR 구간·기간 필터 | 없음 | 없음 (본인 기록은 앱 로그인) | 개인·비상업 이용만, 재배포 금지. 단 "Public stats APIs" 문서 공개 | **메타 통계 후보 (허락 받은 뒤)** |
| HSReplay (`hsreplay.net/api/v1`) | 무료는 픽률·전투 승률·조합 가이드·시간왜곡 픽률. 평균 등수는 유료(Tier7) | 무료 부분은 없음 | 본인 기록은 로그인 필요 | **스크래핑·재게시 명시적 금지** | **데이터원 제외, UI·용어만 참고** |

**결론 한 줄**: 남의 판별 기록(영웅·등수·덱)을 배틀태그로 조회할 수 있는 공개 소스는 **없다**.
공식 리더보드 점수를 주기적으로 저장해 **점수 변화**를 만드는 것이 배틀태그 기반 기능의 전부이고,
판별 기록은 사용자가 직접 남기거나(수동 기록) PC 로그 트래커를 따로 만들어야 한다.

---

## 1. 블리자드 Game Data API (공식 문서)

호스트 `{region}.api.blizzard.com` (`us`·`eu`·`kr`·`tw`), 중국은 `gateway.battlenet.com.cn`. 모든 호출에 OAuth 토큰이 필요하다.
토큰 없이 `kr.api.blizzard.com/hearthstone/cards` 를 부르면 **빈 본문 404** 가 온다 (확인).

| 분류 | 엔드포인트 | 전장 관련 |
|---|---|---|
| Cards | `GET /hearthstone/cards` (Card search) | `gameMode=battlegrounds` 로 전장 카드 |
| Cards | `GET /hearthstone/cards` (Battlegrounds card search) | 전장 전용 파라미터 `tier`(1~6 또는 `hero`), 정렬 `tier:asc` |
| Cards | `GET /hearthstone/cards` (Mercenaries card search) | 무관 |
| Cards | `GET /hearthstone/cards/:idorslug` | `gameMode=battlegrounds` 를 붙여야 등급·황금 버전이 온다 |
| Card Backs | `GET /hearthstone/cardbacks`, `/:idorslug` | 무관 |
| Decks | `GET /hearthstone/deck` (코드/카드 목록) | 무관 |
| Metadata | `GET /hearthstone/metadata`, `/:type` | 하수인 종류·키워드·게임 모드 slug |

전장 카드 검색 파라미터 (문서): `locale`, `gameMode`, `tier`, `attack`, `health`, `minionType`, `keyword`, `textFilter`(locale 필수),
`page`, `pageSize`, `sort`(`tier`·`attack`·`health`·`name` × `asc`/`desc`).

문서의 함정:
- `tier` 는 1~6 이라고 적혀 있지만 실제로는 **7등급**이 있다 (공식 사이트 필터와 카드 수로 확인, §2).
- `tier=hero` 는 공식 사이트 프록시에서 0건이다. 영웅은 `bgCardType=hero` 로 찾는다 (확인).
- `bgCardType`·`bgGameMode` 는 API 레퍼런스에 없다. 게임 모드 가이드가 "공식 전장 페이지 URL 의 파라미터가
  API에서도 동작한다"고만 적어 두었다. Game Data API 쪽에서 실제 동작하는지는 **토큰이 없어 미확인**이다.

플레이어 전적·랭크·리더보드 엔드포인트는 공개 문서에 **없다**.
리더보드 응답 안에 `partner-us.api.blizzard.net/GameDataService/v1/hearthstone/leaderboards-index/...` 링크가 보이지만
이름 그대로 파트너 전용 호스트다.

## 2. 공식 사이트 카드 프록시 — `hearthstone.blizzard.com/ko-kr/api/cards` (확인)

공식 전장 페이지(`/ko-kr/battlegrounds`)가 쓰는 엔드포인트다. 토큰 없이 Game Data API 와 같은 스키마를 준다.

```
GET https://hearthstone.blizzard.com/ko-kr/api/cards?gameMode=battlegrounds&bgCardType=minion&tier=3&pageSize=450&sort=tier:asc,name:asc&locale=ko_KR
```

- **UA 차단**: curl 기본 UA(`curl/8.0`)는 403. 브라우저 UA·`Python-urllib`·임의 UA는 200.
- `pageSize` 최대 **500** (1000·5000 을 줘도 500개). 전장 전체 1,105장 = 3페이지. 500장 응답은 490 KB (gzip 113 KB).
- `Cache-Control: private`. 응답 0.5~1.9초.
- 단일 카드 `/api/cards/{id}` 와 `/api/metadata*` 는 이 프록시에서 **404**. 하수인 종류 이름(`minionTypeId`)은 Game Data API metadata 나 HearthstoneJSON 으로 풀어야 한다.

### 전장 카드 수 (2026-12-06, ko_KR)

| `bgCardType` | 수 | 사이트 이름 |
|---|---:|---|
| `hero` | 125 | 영웅 |
| `minion` | 279 | 하수인 |
| `quest` | 11 | 퀘스트 |
| `reward` | 38 | 보상 |
| `anomaly` | 75 | 변형물 |
| `spell` | 80 | 주문 |
| `trinket` | 240 | 장신구 |
| `timewarp` | 214 | 시간왜곡 |
| `darkGift` | 43 | 어둠의 선물 |
| (전체) | 1,105 | |

하수인 등급별: 1등급 23 · 2등급 38 · 3등급 53 · 4등급 61 · 5등급 58 · 6등급 33 · **7등급 13** (합 279).
모드별: `bgGameMode=solos` 1,056 · `duos` 1,090.

주의: 이 279장은 풀에 들어갈 수 있는 **전체 후보**다. HSReplay 의 현재 시즌 선술집 풀은 하수인 250장
(등급별 21/34/45/55/53/30/12)이라, 공식 데이터만으로는 "이번 시즌에 나오는 하수인"을 알 수 없다.

### 카드 스키마 (전장 부분)

```json
{"id": 122562, "slug": "122562-razorfen-vineweaver", "name": "가시덩굴 덩굴술사",
 "minionTypeId": 43, "attack": 4, "health": 4, "text": "<b>집결</b>: ...", "keywordIds": [109, 360],
 "cropImage": "https://d15f34w2p8l1cc.cloudfront.net/hearthstone/....png",
 "battlegrounds": {"tier": 5, "hero": false, "quest": false, "reward": false,
                   "duosOnly": false, "solosOnly": false, "upgradeId": 122563,
                   "subsetTribes": [43], "image": "...(등급 틀이 들어간 전장 이미지)", "imageGold": ""}}
```

영웅은 `battlegrounds.hero: true`, `heroPowerId`, `companionId`(버디), `armor` 가 있다. `id` 는 **dbfId** 다
(A. F. 케이 = 57944, HSReplay `hero_dbf_id` 와 같다).

## 3. 공식 리더보드 — `.../api/community/leaderboardsData` (확인)

```
GET https://hearthstone.blizzard.com/en-us/api/community/leaderboardsData?region=AP&leaderboardId=battlegrounds&seasonId=19&page=1
```

| 파라미터 | 값 | 확인한 동작 |
|---|---|---|
| `region` | `AP` `EU` `US` | `KR`·`CN` 을 주면 **오류 없이 AP 결과**가 온다. 한국은 AP 에 포함 |
| `leaderboardId` | `battlegrounds`(1인), `battlegroundsduo`(듀오) | 응답 `displayMetaData` 에 `standard wild classic twist arena undergroundarena mercenaries` 도 있다 |
| `seasonId` | 생략 시 현재(20) | API 시즌 번호. 게임 표기와 다르다: **`seasonId 20` = "Season 15"** (`seasonMetaData[].display_name`) |
| `page` | 1부터, 25행 고정 | `pageSize`·`limit` 무시, `page=0` 은 1페이지, 범위를 넘으면 빈 배열 |

응답 행은 `{"rank", "accountid", "rating"}` 세 개뿐이다. `accountid` 는 **`#1234` 가 빠진 배틀태그 이름**이다.

### 규모

| AP 1인 seasonId | 6 | 7 | 8 | 9 | 10 | 11 | 12 | 13 | 14 | 15 | 16 | 17 | 18 | 19 | 20(현재) |
|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|---|
| 등재 인원 | 10,817 | 354,567 | 535,896 | 13,101 | 24,427 | 28,423 | 27,366 | 11,131 | 8,062 | 3,424 | 4,306 | 4,507 | 3,437 | 4,991 | 387 |
| 1위 점수 | 13,912 | 17,020 | 18,312 | 15,875 | 18,002 | 18,021 | 17,667 | 18,482 | 19,320 | 18,119 | 18,310 | 20,009 | 19,310 | 20,285 | 17,614 |

- 0~5 는 0명. 듀오는 seasonId 12 부터 (AP 듀오 12: 2,293 → 19: 816 → 20: 16).
- 등재 기준 점수는 시즌마다 다르다. **AP 시즌19 는 최저 8,000점**이고 4,991명이다.
  컷: 100위 12,977 · 500위 10,300 · 1000위 9,361 · 2000위 8,478 · 3000위 8,103 · 4000위 8,028.
- 현재 시즌(20)은 2026-12-02 에 시작해 AP 387명 · EU 606명 · US 61명 (12-06 기준). 시즌 초반이라 계속 늘어난다.
- 리더보드에 없는 대다수 플레이어(8,000점 미만)의 점수는 **어디에서도 얻을 수 없다**.

### 이름으로 사람을 찾을 때의 문제 (AP 시즌19 전체 4,991행)

- 고유 이름 4,896개. **82개 이름이 2~3번** 나온다 (177행, 3.5%). 예: `겐지` 3, `모험가` 3, `Jason` 3, `暗影風暴` 3.
- 빈 이름 `""` 이 5행.
- 한글 이름 1,152개 (23.5%).
- 같은 이름이 여러 줄이면 이름만으로는 누구인지 모른다. 사용자가 후보 중 고르게 하고, 이후에는 점수 연속성으로 추적해야 한다.

### 속도와 안정성

- 한 페이지 약 **320 KB**. 25행 외에 `displayMetaData`(모든 리더보드 CMS 메타데이터)와 `seasonMetaData`(모든 지역·모드의 시즌 목록)가 매번 붙는다.
- 200페이지 전체 스캔 253~307초 (순차, 0.25초 간격). 429 응답은 한 번도 없었다.
- **불안정 사례 2건**이 실제로 있었다 (같은 날 두 번째 실행):
  1. `seasonId 0~13` 요청이 전부 **502**
  2. 시즌19 스캔 중 `totalPages` 가 200 대신 **4** 로 와서 75행에서 멈춤
  → 수집기는 502 재시도, **첫 페이지의 `totalPages` 고정**, 합계 행 수 = `totalSize` 검사가 필요하다. 세 번째 실행은 200/200 성공.
- curl 기본 UA 는 403 (카드 프록시와 같다).

## 4. Battle.net OAuth (공식 문서)

- 사용자 인증: `GET oauth.battle.net/authorize` → `POST /token` (authorization code, client secret 필요) → `GET /userinfo`
- `/userinfo` 는 "현재 토큰의 사용자 기본 정보"를 준다 (문서). 여기에 배틀태그(`battletag`)가 들어 있다는 것은 널리 알려져 있지만 **직접 호출하지 않아 추정**이다.
- client secret 을 앱에 넣을 수 없으므로 토큰 교환용 서버가 필요하다. 1단계에서는 쓰지 않는다.

## 5. HearthstoneJSON (확인)

- `https://api.hearthstonejson.com/v1/latest/koKR/cards.json` — 11.2 MB (gzip 1.84 MB), **36,802장**, 2026-12-01 갱신
- 전장 필드: `techLevel`(등급), `isBattlegroundsPoolMinion`, `battlegroundsHero`, `battlegroundsPremiumDbfId`(황금), `isBattlegroundsPoolSpell`,
  `isBattlegroundsDuosExclusive`, `battlegroundsTimewarpCard`, `isBattlegroundsDarkGift`, `battlegroundsBuddyDbfId` 등
- **교차 검증**: 풀 하수인 279장, 등급별 23/38/53/61/58/33/13 이 공식 프록시와 **완전히 같다**. 전장 영웅 125명도 같다.
- `id`(문자열, 예 `BG19_010`) 와 `dbfId`(숫자) 를 둘 다 준다. Firestone 은 문자열 ID, 공식·HSReplay 는 dbfId 를 쓰므로 **둘을 잇는 사전**으로 쓴다.
- 이미지: `art.hearthstonejson.com/v1/render/latest/koKR/256x/{id}.png`, `/v1/256x/{id}.jpg`, `/v1/tiles/{id}.png` 모두 200.
- 사이트는 CC0, 카드 데이터 저작권은 블리자드에 있다고 명시. HearthSim(HSReplay 운영사) 프로젝트다.

## 6. Firestone — `static.zerotoheroes.com` (확인)

Overwolf 트래커 Firestone 의 웹(`www.firestoneapp.com/battlegrounds/...`)이 부르는 정적 JSON 이다. 인증 없이 gzip JSON 으로 온다.
`Cache-Control: max-age=28800` (8시간), 파일 안 `lastUpdateDate` 는 몇 시간 간격으로 갱신된다.

| 데이터 | 경로 (`static.zerotoheroes.com/api/bgs/` 아래) | 크기 | 핵심 |
|---|---|---|---|
| 영웅 통계 | `hero-stats-v3/{mmr}/{period}/overview-from-hourly.gz.json` | 549 KB (gz 82 KB) | 117명, 평균 등수·표준오차·등수 분포·턴별 전투 승률·턴별 스탯·**종족 조합별 영향** |
| 선술집 타이밍 | `hero-stats-v3/{mmr}/{period}/tavern-stats.gz.json` | 3.0 MB | 영웅별 턴당 등급 도달률, 상위·하위 MMR 비교 |
| 보드 타이밍 | `hero-stats-v3/{mmr}/{period}/tavern-board-stats.gz.json` | 4.6 MB | 보드 강도별 비교 |
| 어둠의 선물 | `hero-stats-v3/{mmr}/{period}/dark-gift-picks.gz.json` | 14 KB | 선물 41종 픽 |
| 카드 통계 | `card-stats/{mmr}/{period}/overview-from-hourly.gz.json` | 1.6 MB | 991장, 플레이 시 평균 등수 vs 미플레이, 턴별 |
| 조합 통계 | `comp-stats/{period}/overview-v3.gz.json` | 323 KB | 아키타입 41개, MMR 구간별 평균 등수, 영웅별 |
| 조합 공략 | `/hearthstone/data/battlegrounds-strategies/bgs-comps-strategies.gz.json` | 38 KB | 45개 (첫 항목은 `#N/A` 쓰레기 행) |

필터 (확인):
- `{mmr}`: `mmr-100`(전체) · `mmr-50` · `mmr-25` · `mmr-10` · `mmr-1`. 표본: 385,997 → 192,692 → 93,679 → 38,442 → 3,873판
- MMR 구간 경계 (파일 안 `mmrPercentiles`): 상위 50% = 2,759 · 25% = 4,500 · 10% = 6,066 · 1% = 8,394
- `{period}`: `last-patch` · `past-three` · `past-seven` · `all-time` (1,277,244판). `past-3`·`past-7` 은 403
- 장신구·변형물·듀오 경로(`trinket-stats`, `anomaly-stats`, `...-duo`)는 403 (없음). `quest-stats` 는 있으나 이번 시즌 0건

숫자 해석 주의:
- 영웅 평균 등수의 판수 가중 평균이 **3.924** 다. 8인 게임 전체라면 4.5 여야 하므로, 트래커 사용자 = 평균보다 잘하는 표본이다.
- 웹 화면의 숫자는 원시 평균이 아니다. 드레스타가스 원시 `averagePosition` 3.201 / 화면 3.31.
  `conservativePositionEstimate` = 평균 + 3 × 표준오차로 보인다 (첫 영웅 4.08 + 3×0.068 = 4.284 로 일치).
- ID 는 문자열 카드 ID (`TB_BaconShop_HERO_16`, `BG19_010`). 종족은 숫자 (`tribe: 11`).

약관과 공개 정도:
- 공식 문서 [Developer resources](https://www.firestoneapp.com/docs/developer-resources) 가 "Public stats APIs for Battlegrounds" 라며 경로를 공개한다 (문서 경로는 `bgs-global-stats-…` 등 구버전).
- 그러나 이용약관(github `tos.md`)은 **개인·비상업 이용만** 허락하고 복제·배포·전시를 금지한다.
- → 앱에 넣으려면 **운영자(Zero to Heroes)에게 서면 허락**을 받는 것이 전제다.

## 7. HSReplay — [hsreplay-benchmark.md](hsreplay-benchmark.md)

요약: 무료 API 는 영웅 **픽률**(`heroes/free`), 영웅별 **라운드 전투 승률**, 조합 가이드(JeefHS), 시간왜곡 픽률, 현재 선술집 풀(324장)까지다.
영웅 평균 등수·최고 조합은 유료(Tier7) 잠금이고, 약관이 **스크래핑·재게시를 명시적으로 금지**한다. 데이터원에서 뺀다.

---

## 8. 결론: 무엇을 어디서 가져오나

| 앱 기능 | 소스 | 상태 |
|---|---|---|
| 카드 도감 (영웅·하수인·장신구·퀘스트·보상·변형물·주문·시간왜곡·어둠의 선물, 한국어·이미지) | 공식 카드 프록시 (ko_KR) | 바로 가능 |
| 하수인 종류 이름, 카드 문자열 ID ↔ dbfId | HearthstoneJSON | 바로 가능 |
| 배틀태그 → 현재 순위·점수 | 공식 리더보드 (이름 일치 + 후보 선택) | 바로 가능. **리더보드 등재자만** |
| 점수 변화 그래프·판당 점수 변동 | 공식 리더보드를 수집기가 주기적으로 저장 | 수집을 시작한 시점부터만 |
| 판 끝난 직후 점수 갱신 | 앱이 마지막 순위 근처 페이지만 직접 조회 | 바로 가능 |
| 지난 시즌 최종 순위 | 공식 리더보드 `seasonId` | 바로 가능 |
| 영웅 티어·평균 등수·종족 영향, 조합·카드 통계 | Firestone | **허락 받은 뒤** |
| 판별 기록 (영웅·등수·최종 보드) | 공개 소스 없음 → 수동 기록(앱) 또는 PC 로그 트래커 | 수동 기록은 바로 가능 |
| 리더보드 밖(8,000점 미만) 사용자의 점수 | 없음 | 불가 → 수동 기록으로 대체 |
