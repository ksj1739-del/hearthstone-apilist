# 하스스톤 전장 전적 앱 설계

작성일 2026-12-06. 근거 조사: [docs/research/2026-12-06](research/2026-12-06/README.md), HSReplay 벤치마킹: [hsreplay-benchmark.md](research/2026-12-06/hsreplay-benchmark.md).
참고 구조: `C:/claude_project/tft_deck_app` (FloaTFT). 수집기 → 정적 JSON 피드 → 안드로이드 앱 구조를 그대로 따른다.

기준 시점: 전장 시즌 15 (리더보드 `seasonId 20`), 패치 37.2.0. 이 문서의 수치는 2026-12-06 에 직접 호출해 확인한 값이다.

## 0-1. 개발하면서 바뀐 결정 (2026-12-06)

아래 본문은 처음 설계다. 구현하면서 다음을 바꿈다. **이 표가 본문보다 우선한다.**

| 항목 | 처음 설계 | 바뀐 구현 | 이유 |
|---|---|---|---|
| 데이터 경로 | 수집기 → GitHub 피드 → 앱 | **앱이 직접 호출**이 기본, 피드는 선택 | 리더보드 한 페이지가 gzip 17 KB(전체 200페이지도 3.3 MB)라 폰에서 충분하다. 서버·저장소 없이 바로 쓸 수 있다 |
| 메타 통계 | Firestone 허락 후 3단계 | **켜져 있음** (앱이 Firestone 정적 JSON 직접 호출, 6시간 캐시) | 개인·비상업 이용. Firestone 약관이 허락하는 범위다. 배포·공개는 하지 않는다 |
| 카드 도감 갱신 | 수집기만 | APK 동봉본(수집기 결과) + 앱이 주 1회 직접 갱신 (`CardRefresher`, 수집기와 같은 규칙) | 패치 때 앱을 다시 빌드하지 않아도 된다. HearthstoneJSON(1.8 MB)은 새 카드가 있을 때만 받는다 |
| 점수 이력 | 수집기 샤드 | **나·즐겨찾기는 기기가 직접 기록** (`ScoreWatchWorker`, 15/30/60분). 다른 사람 이력은 피드를 켜야 보인다 | 내가 보는 사람만 기록하면 호출은 판당 1~3페이지(50 KB 안팎)다 |
| 판 기록 저장 | Room | JSON 파일 (`matches.json`) | 개인 규모(수천 줄)에 충분하고 의존성이 늘지 않는다 |
| 판 종료 후 입력 | 오버레이 칩 | **알림** → 누르면 영웅·등수 입력 시트 | PC에서 해도 폰으로 받을 수 있고, 다른 앱 위 그리기 권한이 필요 없다 |
| 폰 하스스톤 감지 | 2단계 | 선택 기능으로 구현 (`LiveWatchService`, UsageStats) | 하스스톤이 뒤로 가면 20초 뒤, 앞에 있는 동안 6분마다 확인 |
| 판별 기록 | 4단계(PC 로그 트래커) | **구현** (`pc_agent/`): Power.log 에서 영웅·등수·최종 보드·로비·종족을 뽑아 같은 와이파이의 앱에 HTTP 로 넘긴다. 리더보드 점수 변화와 90분 안이면 한 줄로 합친다 | 사용자가 보고 싶은 건 점수가 아니라 '방금 판'. 이 PC 에 로그가 이미 켜져 있었다. MMR 은 로그에 없다 |
| 배틀태그 전적 | 공개 소스 없음 | **PC 에이전트 → GitHub `data/players/<이름-숫자>.json` → 앱** (등록한 배틀태그로 어디서든). MMR 은 HDT 기록에서 | 공개 배틀태그 조회 서비스는 리더보드 등재자만. 상대 이름은 올리지 않는다 |
| 홈 구성 | 점수 카드 중심 | 방금 판 카드 → 최근 10판 등수 줄 → MMR(리더보드 밖)/점수 그래프 → 통계 → 종족별 → 최근 판 | 페르소나 리뷰 (`docs/review/2026-12-07-personas.md`) |
| 영웅 초상 | 공식 cropImage | HearthstoneJSON 원화 256px | 공식 잘린 그림 일부가 거의 빈 파일(강화로봇 883바이트). 원화는 125명 전원 확인 |
| 표본 편향 | — | 메타 등급은 절대값이 아니라 **같은 표본 평균 대비**로 매긴다 (S ≤ −0.45, A ≤ −0.2, B ≤ +0.1, C ≤ +0.35) | 트래커 사용자 표본의 평균 등수가 4.5가 아니라 약 3.9다 |

## 0. 한 줄 결론 (처음 설계)

| 항목 | 결정 |
|---|---|
| 앱이 해 주는 일 | 배틀태그를 등록하면 **전장 순위·점수·점수 변화**를 보여 주고, 판이 끝날 때마다 점수 변동을 기록한다. 전장 카드 도감을 한국어로 제공한다 |
| 롤체 전적앱과 다른 점 | **남의 판별 기록(영웅·등수·덱)을 조회할 공개 소스가 없다.** 공식 리더보드 점수가 유일한 공개 신호라 "전적" = 점수 이력이다. 내 판별 기록은 판 감지 + 1탭 입력으로 직접 쌓는다 |
| 프로필 데이터 | 공식 리더보드 (`hearthstone.blizzard.com/.../leaderboardsData`). 등재자(AP 시즌19 기준 8,000점 이상, 약 5천 명)만 |
| 점수 이력 | 수집기가 리더보드를 주기적으로 저장해 만든다. **수집 시작 이후만** 존재한다 |
| 카드 도감 | 공식 사이트 카드 프록시 (ko_KR, 1,105장) + HearthstoneJSON (ID 사전) |
| 메타 통계 (영웅 티어 등) | Firestone. **운영자 허락을 받은 뒤** 켠다 (기능 플래그) |
| HSReplay | 데이터원 제외(약관이 스크래핑·재게시 금지). UI·용어만 참고 |
| 플랫폼 | 안드로이드, Kotlin + Jetpack Compose (FloaTFT 와 같은 스택) |
| 서버 | 없음. 수집기는 GitHub Actions, 피드는 정적 파일 (`raw.githubusercontent.com` → 커지면 Cloudflare R2) |
| 개인 정보 | 배틀태그는 기기에만 저장한다. 서버로 보내지 않는다 |

---

## 1. 데이터 소스와 역할

| 역할 | 소스 | 호출 주체 | 빈도 |
|---|---|---|---|
| 카드 도감 본체 | 공식 카드 프록시 `hearthstone.blizzard.com/ko-kr/api/cards?gameMode=battlegrounds` | 수집기 | 하루 1회 + 패치 직후 수동 |
| 카드 ID 사전, 종족 이름 | HearthstoneJSON `api.hearthstonejson.com/v1/latest/koKR/cards.json` | 수집기 | 하루 1회 |
| 리더보드 전체 스냅샷 | 공식 리더보드 `.../api/community/leaderboardsData` | 수집기 | AP 1인 매시, 나머지 3시간 |
| 내 점수 즉시 갱신 | 공식 리더보드 (내 순위 근처 1~3페이지만) | 앱 (기기) | 판 종료 감지 시, 수동 새로고침 |
| 시즌 목록·표기명 | 리더보드 응답의 `seasonMetaData` | 수집기 | 하루 1회 |
| 메타 통계 | Firestone `static.zerotoheroes.com/api/bgs/...` | 수집기 (허락 후) | 하루 2회 |

### 1.1 통합 키

- 카드: **dbfId** (숫자). 공식 프록시 `id`, HSReplay `hero_dbf_id` 와 같다.
- Firestone 은 문자열 카드 ID (`TB_BaconShop_HERO_16`) → HearthstoneJSON `{id, dbfId}` 로 변환.
- 플레이어: `(region, mode, season, name)`. 리더보드에 `#1234` 가 없어 이름이 같은 사람을 구분할 수 없다(§4.3).

### 1.2 조사에서 나온 제약 (설계에 반영)

| 제약 | 근거 | 대응 |
|---|---|---|
| curl 기본 UA 는 403 | 카드·리더보드 둘 다 | 수집기는 고정 UA `hs-bg-app/<버전> (+저장소 URL)` 사용 (임의 UA 200 확인) |
| 리더보드 502, `totalPages` 가 갑자기 작게 오는 응답 | 같은 날 실측 3회 중 1회 | 재시도 + 첫 페이지 `totalPages` 고정 + 행 수 검사 (§3.3) |
| `region=KR` 은 AP 결과를 그대로 준다 | 실측 | 지역은 `AP`·`EU`·`US` 셋만. 한국 사용자 기본값 AP |
| `seasonId` ≠ 게임 시즌 번호 | `seasonId 20` = "Season 15" | 화면에는 `display_name` 만 쓴다 |
| 리더보드 한 페이지 약 320 KB (메타데이터 포함) | 실측 | 앱 직접 호출은 1~3페이지로 제한, 판 종료 시에만 |
| 공식 데이터는 "이번 시즌 풀"을 모른다 (279 vs 250) | HSReplay `meta_periods/live` 와 비교 | 1단계는 전체 후보를 보여 주고, "이번 시즌" 배지는 Firestone 허락 후 `card-stats` 등장 여부로 |
| 카드 프록시 `pageSize` 최대 500, 단일 카드·metadata 404 | 실측 | 목록 3페이지로 전부 받고, 종족 이름은 HearthstoneJSON |
| 문서의 `tier` 1~6 은 틀림 (7등급 13장) | 실측 | 등급 필터 1~7 |

---

## 2. 전체 구조

```
hearthstone_apilist/            (이 저장소. 앱 저장소 이름은 추후 결정)
  collector/                    파이썬, 표준 라이브러리만 (FloaTFT 와 같은 원칙)
    net.py                        UA·재시도·gzip·지연 공용
    fetch_cards.py                공식 프록시 + HearthstoneJSON → data/cards.json
    fetch_leaderboard.py          리더보드 스캔 → latest / 이력 샤드 / 시즌 확정본
    fetch_meta.py                 (3단계) Firestone → data/meta/*.json
    verify.py                     배포해도 되는지 검사 (CI 게이트)
  data/                         수집 결과. 앱은 여기만 읽는다
  android/                      Kotlin + Compose 앱
  tools/probe_endpoints.py      소스 실측 스크립트 (이미 있음)
  docs/                         조사·설계 문서
  .github/workflows/
    cards.yml                     매일 05:00 KST
    leaderboard.yml               매시 (AP 1인), 3시간마다 (나머지)
```

수집을 앱 밖에 두는 이유는 FloaTFT 와 같다. 원본이 공개 API 가 아니라 시즌·패치마다 경로와 스키마가 흔들린다.
**수집기만 고치면 되고 앱은 다시 배포하지 않아도 된다.**

---

## 3. 수집기

### 3.1 카드 (`fetch_cards.py`, 매일)

1. 공식 프록시를 `bgCardType` 9종(`hero minion quest reward anomaly spell trinket timewarp darkGift`)별로 `pageSize=500` 페이지 순회 (총 약 1,105장, 요청 10회 안팎)
2. `bgGameMode=solos` / `duos` 를 각각 한 번 더 받아 카드별 `modes: ["solos","duos"]` 를 만든다 (`duosOnly`/`solosOnly` 필드와 교차 확인)
3. HearthstoneJSON koKR 을 받아 `dbfId → {cardId, races[], techLevel, isBattlegroundsPoolMinion}` 사전을 만든다
4. 합쳐서 `data/cards.json` 생성. 검색 인덱스(이름·초성·종족·키워드)도 여기서 만든다
5. 교차 검사: 공식 하수인 수 = HearthstoneJSON 풀 하수인 수, 등급별 분포 일치 (2026-12-06: 279, 23/38/53/61/58/33/13 일치)

이미지는 공식 CDN(`d15f34w2p8l1cc.cloudfront.net`) URL 을 그대로 쓴다. `battlegrounds.image` 는 등급 틀이 들어간 전장 전용 이미지다.
앱이 처음 실행될 때 바로 보이도록 자주 보는 영웅 125명 초상만 APK 에 넣을지는 2단계에서 결정한다.

### 3.2 리더보드 (`fetch_leaderboard.py`)

대상과 주기:

| 대상 | 주기 | 근거 |
|---|---|---|
| AP 1인 | 매시 | 한국 사용자 대부분. 시즌 말 약 200페이지 = 4~5분 |
| AP 듀오, EU·US 1인·듀오 | 3시간 | 규모가 작다 (12-06 기준 EU 606, US 61, AP 듀오 16명) |
| 지난 시즌 확정본 | 시즌 전환 후 1회 | `seasonId` 지정으로 언제든 다시 받을 수 있다 |

한 번 실행:

1. 1페이지를 받아 `seasonId`, `totalPages`, `totalSize`, `seasonMetaData` 를 읽는다
2. `seasonId` 가 저장된 현재 시즌보다 크면 **시즌 전환**: 이전 시즌을 `seasonId` 지정으로 끝까지 받아 `final.json` 으로 동결
3. 2페이지부터 `totalPages` 까지 순차 호출 (0.25초 간격, 502 는 2·4·6·8·10초 재시도, 다른 `totalPages` 가 오면 재시도)
4. 검사(§3.3) 통과 시 `latest.json` 교체
5. 직전 `latest.json` 과 비교해 **점수가 바뀐 이름만** 이력 샤드에 한 점씩 추가
6. 바뀐 샤드만 커밋

이력 샤드: `data/lb/{region}-{mode}/s{seasonId}/players/{xx}.json`, `xx` = 소문자 이름 SHA-1 앞 2자리 (256개).

```json
{"겐지": [[1796548800, 412, 9873], [1796552400, 398, 9912]]}
```

`[유닉스시각, 순위, 점수]`. 이름이 겹치는 사람은 같은 키 아래 배열 여러 개로 둔다 (§4.3).
크기 추정: 등재자 5천 명 × 시즌 동안 변화 300점 × 12바이트 ≈ 18 MB/시즌, 샤드당 약 70 KB. 앱은 내 샤드 하나만 받는다.

수집기 시점의 한계: 한 시간 사이 여러 판을 하면 한 점으로 합쳐진다. 화면에서 이 이력은 "1시간 단위 점수"라고 표기하고, 판 단위는 앱의 기기 측 감지(§5.3)가 맡는다.

### 3.3 검증 (`verify.py`) — 통과 못 하면 커밋하지 않는다

카드:
- 전체 ≥ 1,000, 영웅 ≥ 100, 하수인 ≥ 250, 등급 1~7 각각 ≥ 5장
- 한국어 이름 누락 0, 하수인 전장 이미지 URL 누락 0
- 공식 하수인 수 = HearthstoneJSON 풀 하수인 수 (다르면 경고만, 이슈로 알림)

리더보드:
- 받은 행 수 = 1페이지의 `totalSize`
- 순위가 1부터 빈틈없이 이어짐, 점수가 순위를 따라 증가하지 않음
- 모든 페이지의 `totalPages`·`seasonId` 가 1페이지와 같음
- 같은 시즌인데 직전보다 행 수가 20% 넘게 줄면 거부 (잘린 페이지네이션 방어)
- 빈 이름 `""` 행은 이력에 넣지 않음 (AP 시즌19 에 5행)

실패하면 FloaTFT 처럼 `collector` 라벨 이슈를 하나만 열고, 앱은 직전 데이터를 계속 쓴다.

### 3.4 GitHub Actions 비용

- 공개 저장소면 Actions 분 제한이 없다. 비공개면 월 2,000분이라 매시 5분 수집(월 약 3,600분)은 넘는다 → 비공개로 갈 경우 AP 1인도 2시간 주기로.
- GitHub cron 은 정시 보장이 없다(지연·누락 가능). 이력 시각은 예약 시각이 아니라 **실제 수집 시각**을 쓴다.
- 저장소가 1 GB 에 가까워지면 이력 샤드를 Cloudflare R2(무료 10 GB) 로 옮기고 `version.json` 의 `historyBase` 만 바꾼다.

---

## 4. 데이터 피드 (`data/`)

```
data/
  version.json                       수백 바이트. 앱은 이것만 먼저 받는다
  cards.json                         도감 (~1,105장 + 검색 인덱스)
  seasons.json                       지역×모드별 시즌 목록, 표기명, 확정 인원
  lb/AP-solo/latest.json             현재 시즌 전체 [[rank, name, rating], ...]
  lb/AP-solo/s20/players/00..ff.json 점수 이력 샤드
  lb/AP-solo/s19/final.json          지난 시즌 확정본
  lb/{AP-duo,EU-solo,EU-duo,US-solo,US-duo}/...
  meta/heroes.json                   (3단계) 영웅 통계 요약
  flags.json                         {"metaStats": false, ...} 원격 기능 스위치
```

### 4.1 `version.json`

```json
{
  "schemaVersion": 1,
  "generatedAt": "2026-12-06T12:00:00Z",
  "season": {"id": 20, "display": "시즌 15", "patch": "37.2.0"},
  "hashes": {"cards": "…", "seasons": "…", "lb/AP-solo/latest": "…"},
  "lb": {"AP-solo": {"seasonId": 20, "rows": 387, "fetchedAt": "…", "cutoffs": {"100": 0, "500": 0}}},
  "sources": {"cardsProxy": "ok", "hsjson": "ok", "leaderboard": "ok", "firestone": "off"},
  "historyBase": "https://raw.githubusercontent.com/<계정>/<저장소>/main/data/"
}
```

동기화는 FloaTFT 와 같다. `version.json` 의 해시를 비교해 바뀐 파일만 받고, 임시 파일에 쓴 뒤 교체한다.

### 4.2 `cards.json` 한 장

```json
{"dbfId": 70790, "cardId": "BG19_010", "type": "minion", "tier": 2,
 "name": "하수도 쥐", "text": "<b>죽음의 메아리:</b> <b>도발</b> 능력이 있는 2/3 거북이를 소환합니다.",
 "tribes": ["BEAST"], "attack": 3, "health": 2, "keywords": ["DEATHRATTLE"],
 "image": "https://d15f34w2p8l1cc.cloudfront.net/hearthstone/…", "imageGold": "…",
 "upgradeDbfId": 70801, "modes": ["solos", "duos"]}
```

영웅은 `heroPowerDbfId`, `buddyDbfId`, `armor`. 장신구·퀘스트·보상·변형물·주문·시간왜곡·어둠의 선물은 `type` 으로 구분한다.

### 4.3 이름 충돌 처리

AP 시즌19 실측: 고유 이름 4,896개 중 **82개가 2~3번** 나온다(177행), 빈 이름 5행.

- 등록 시: 이름 일치 행이 여러 개면 순위·점수를 보여 주고 사용자가 고른다
- 이후 추적: 직전에 고른 행과 **점수가 가장 가까운** 같은 이름 행을 같은 사람으로 본다 (한 시간 사이 변화는 수백 점 이내)
- 이력 샤드에서는 같은 이름 배열 여러 개를 같은 규칙으로 이어 붙인다
- 대소문자: 블리자드 이름 비교 규칙을 확인하지 못했다. 등록 매칭은 대소문자 무시로 후보를 넓히고 선택을 받는다

---

## 5. 앱

Kotlin + Jetpack Compose, minSdk 26, targetSdk 35. 라이브러리는 FloaTFT `libs.versions.toml` 과 같은 조합
(Compose BOM, Navigation, WorkManager, kotlinx.serialization, Coil).

```
data/      Models · CardRepository · CardSearch · LeaderboardRepository · ProfileRepository · HistoryRepository
sync/      FeedSyncWorker (WorkManager)
ingame/    GameDetector (UsageStats) · MatchWatcher · MatchLog
overlay/   OverlayService · ResultChip · HeroPicker (3단계)
ui/        home · leaderboard · player · codex · meta(3단계) · settings
```

DB 를 쓰지 않는 이유는 FloaTFT 와 같다. 도감 1,105장은 파일 + 메모리 인덱스로 충분하다.
예외로 **내 판 기록(MatchLog)** 은 계속 쌓이므로 Room 테이블 하나를 둔다.

### 5.1 화면

| 화면 | 내용 | 데이터 |
|---|---|---|
| **홈 (내 프로필)** | 배틀태그, 1인/듀오 탭, 현재 순위·점수, 오늘 변화(+/−), 시즌 최고, 점수 그래프, 최근 판 목록 | latest + 내 샤드 + MatchLog |
| **리더보드** | 지역·모드·시즌 선택, 이름 검색(부분·초성), 컷 줄(100/500/1000위), "내 위치로" | latest / final |
| **플레이어 상세** | 다른 등재자의 점수 그래프·시즌 기록, 즐겨찾기(친구 추적) | 샤드 |
| **도감** | 탭: 영웅 · 하수인 · 주문 · 장신구 · 퀘스트/보상 · 변형물 · 시간왜곡 · 어둠의 선물. 등급 1~7 버튼, 종족 필터, 1인/듀오. 상세: 황금 버전, 업그레이드, 영웅 능력·버디 | cards.json |
| **메타 (3단계)** | 영웅 티어(평균 등수 기본 정렬), 픽률, 등수 분포 8칸, MMR 구간·기간 선택, 표본·갱신 시각 줄. 영웅 상세: 종족 영향, 라운드별 전투 승률, 선술집 등급 도달 타이밍 | meta/*.json |
| **설정** | 배틀태그 관리, 지역, 데이터 출처 상태(`version.sources`), 권한 안내 | |

HSReplay 에서 빌린 원칙(벤치마킹 §5): 목록 위에 기준·표본 줄을 항상 보이고, 값이 없으면 비워 두고 "데이터 없음"이라고 쓴다.

### 5.2 배틀태그 등록

1. `이름#1234` 와 지역(기본 AP)을 입력받는다. 기기에만 저장한다
2. `latest.json` 에서 이름을 찾는다
   - 1건: 바로 연결
   - 여러 건: 후보 선택 (§4.3)
   - 0건: "리더보드 밖이에요 (현재 컷 N점)" 상태로 저장. 동기화 때마다 다시 찾는다. 판 기록(§5.3)은 그대로 쓸 수 있다
3. `#1234` 는 표시용으로만 둔다 (리더보드 매칭에는 쓸 수 없다). 2단계 이후 Battle.net 로그인으로 본인 확인을 붙일 수 있다

### 5.3 판 감지와 내 판 기록

FloaTFT `ingame/GameDetector` 와 같은 방식(UsageStats 로 게임 앱 전면 감지)을 쓴다. 하스스톤 안드로이드 패키지명은 `com.blizzard.wtcg.hearthstone` 로 알려져 있다 (**추정, 실기기 확인 필요**).

- 하스스톤이 전면에 있는 동안 10분마다, 그리고 전면에서 내려갈 때 내 순위 근처 페이지를 조회한다
  - 페이지 = ⌈마지막 순위 / 25⌉, 못 찾으면 ±1, 그래도 없으면 점수로 이진 탐색 (최대 약 8회)
  - 한 번 조회 320 KB × 1~3페이지. 3시간 플레이 시 약 20~30 MB 라서 "모바일 데이터에서는 판 종료 때만" 옵션을 둔다
- 점수가 바뀌면 판 하나로 기록: `{시각, 이전 점수, 이후 점수, 변화}`. 전장 한 판은 보통 10분 이상이라 10분 간격이면 대부분 한 판씩 잡힌다
- 기록 직후 오버레이 칩(또는 알림)으로 **영웅·등수 1탭 입력**을 받는다 (선택). 입력이 쌓이면 "내 영웅별 평균 등수"를 만든다
- 리더보드 밖 사용자는 점수 조회 없이 수동 입력만으로 같은 화면을 쓴다

이 기록은 기기 밖으로 나가지 않는다.

### 5.4 오버레이 (2~3단계)

FloaTFT 오버레이 구조(`TYPE_APPLICATION_OVERLAY`, 포그라운드 서비스, `FLAG_NOT_FOCUSABLE`, 드래그·위치 기억)를 재사용한다.
- 2단계: 판 종료 후 결과 입력 칩
- 3단계(메타 허락 후): 영웅 선택 도우미. 제시된 영웅 이름을 초성으로 검색해 평균 등수·픽률을 나란히 비교. 자동 인식(화면 캡처)은 하지 않는다

---

## 6. 단계별 범위

| 단계 | 범위 | 끝났다는 기준 |
|---|---|---|
| **0 조사** | 소스 실측, 이 문서 | 완료 (2026-12-06) |
| **1 MVP** | 수집기: 카드 + 리더보드 latest(이력 없음) + verify + Actions. 앱: 도감, 리더보드, 배틀태그 등록, 내 순위·점수, 수동 새로고침 | AP 1인 latest 가 매시 갱신되고, 등록한 이름의 순위가 앱에 나온다 |
| **2 이력** | 이력 샤드, 시즌 확정본, 점수 그래프, 친구 추적, 판 감지 + 판 기록 + 결과 입력 칩 | 한 판 끝나고 10분 안에 점수 변화가 기록된다 |
| **3 메타** | Firestone 허락 → `fetch_meta.py`, 메타 화면, 영웅 선택 도우미 | 허락 메일 확보 후 `flags.metaStats=true` |
| **4 선택** | Battle.net OAuth 본인 확인(토큰 교환 서버 필요), PC 로그 트래커 연동 | 별도 결정 |

### 6.1 작업 패키지 (파일 소유가 겹치지 않게)

| 패키지 | 소유 파일 | 의존 |
|---|---|---|
| A 수집기 공용·카드 | `collector/net.py`, `fetch_cards.py`, `verify.py`(카드 부분) | — |
| B 리더보드 수집 | `collector/fetch_leaderboard.py`, `verify.py`(리더보드 부분), `.github/workflows/leaderboard.yml` | A 의 `net.py` |
| C 앱 골격·동기화 | `android/` 골격, `data/Models.kt`, `sync/` | 피드 스키마(§4) |
| D 도감 화면 | `ui/codex/`, `data/CardRepository.kt`, `CardSearch.kt` | C |
| E 프로필·리더보드 화면 | `ui/home/`, `ui/leaderboard/`, `ui/player/`, `data/Leaderboard*`, `Profile*` | C, B |
| F 판 감지·오버레이 (2단계) | `ingame/`, `overlay/` | E |

### 6.2 테스트

FloaTFT 처럼 단위 테스트가 **실제 피드 파일**을 읽는다. 스키마가 바뀌면 앱 테스트에서 먼저 깨진다.
- 수집기: `docs/research/2026-12-06/samples/` 의 실제 응답으로 파서 테스트 (502·잘린 페이지네이션 재현 케이스 포함)
- 앱: 이름 충돌 매칭, 순위→페이지 계산, 이진 탐색, 점수 변화 → 판 기록 변환

---

## 7. 위험과 대응

| 위험 | 영향 | 대응 |
|---|---|---|
| 비공개 엔드포인트(카드 프록시·리더보드) 경로·스키마 변경 | 수집 중단 | verify 게이트 + 이슈 알림, 앱은 직전 데이터 유지. `tools/probe_endpoints.py` 로 재확인 |
| 리더보드 502·잘린 응답 | 잘못된 스냅샷 | §3.3 검사로 거부 |
| 블리자드 웹사이트 약관의 자동 수집 조항 | 법적 | **미확인**. 1단계 착수 전에 블리자드 웹사이트 이용약관·개발자 API 약관을 읽고 기록한다. 호출 빈도는 시간당 수백 회 이내로 제한 |
| Firestone 허락 거절 | 메타 기능 없음 | 3단계를 접고, 내 판 기록 기반 "내 통계"로 대체 |
| 이름 충돌·이름 변경 | 엉뚱한 사람 추적 | 후보 선택 + 점수 연속성. 이름을 바꾸면 사용자가 다시 등록 |
| 이력 축적에 대한 거부감 (공개 정보지만 누적은 프로파일링) | 신고·삭제 요청 | 리더보드 등재자 이름·순위·점수만 저장, 삭제 요청 시 해당 이름 샤드 항목 제거 절차를 README 에 명시 |
| 저장소 용량·Actions 한도 | 수집 중단 | §3.4 (공개 저장소 또는 주기 조정, R2 이전) |
| 하스스톤 앱 패키지명·UsageStats 동작 차이 | 판 감지 실패 | 실기기 확인 전까지 수동 새로고침을 기본으로 |

---

블리자드 엔터테인먼트가 보증하거나 후원하는 앱이 아니다. 카드 데이터와 이미지의 저작권은 블리자드에 있다.
