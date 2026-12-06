# 전장 기록 (hearthstone_apilist)

하스스톤 **전장(Battlegrounds)** 개인용 안드로이드 앱. 배틀태그를 등록해 두면 공식 리더보드에서 내 순위·점수를 계속 추적하고,
점수가 바뀔 때마다 판을 자동으로 기록한다. 영웅·등수를 한 번 눌러 남기면 내 영웅별 성적이 쌓인다.
메타(영웅 티어·조합)와 한국어 카드 도감도 들어 있다.

현재 대상: **전장 15시즌** (리더보드 `seasonId 20`) / 패치 37.2.0 · 도감 1,105장 · 개인·비상업 용도

---

## 구조

```
android/            Kotlin + Jetpack Compose 앱 (com.hsbg.tracker)
pc_agent/           PC 에이전트: 하스스톤 로그 -> 판 기록(영웅·등수·최종 보드·로비) -> 같은 와이파이의 폰
  bg_log_parser.py    Power.log 파서 (표준 라이브러리)
  hs_bg_agent.py      감시 + HTTP 서버 (포트 8765)
  start_agent.bat     창 띄워서 실행 / install_startup.ps1  로그인할 때 자동 실행
collector/          파이썬 수집기, 표준 라이브러리만 (선택: 호스팅용)
  fetch_cards.py      공식 카드 프록시 + HearthstoneJSON -> data/cards.json (APK 동봉본)
  fetch_leaderboard.py 리더보드 스냅샷 + 점수 이력 샤드 (GitHub Actions 로 돌릴 때만)
  verify.py           배포해도 되는지 검사 (CI 게이트)
data/               수집 결과
.github/workflows/  collect.yml (선택: 매시 리더보드, 매일 카드)
tools/probe_endpoints.py  데이터 소스 실측 스크립트
docs/
  design.md           설계 (맨 앞 '바뀐 결정' 표가 최신)
  review/2026-12-07-personas.md  페르소나 5명 리뷰와 반영 내역
  research/2026-12-06/ 데이터 소스 조사, HSReplay 벤치마킹, 응답 샘플
```

### 서버 없이 동작한다

리더보드 한 페이지가 gzip 17 KB(시즌 말 200페이지 전체도 3.3 MB)라 **앱이 블리자드·Firestone 을 직접 부른다.**
수집기와 GitHub Actions 는 "즐겨찾기하지 않은 사람의 점수 이력까지 보고 싶을 때" 켜는 선택 사항이다
(설정 화면의 '피드 주소'에 `https://raw.githubusercontent.com/<계정>/<저장소>/main/data/` 를 넣으면 쓴다).

| 데이터 | 출처 | 앱에서 |
|---|---|---|
| 카드 도감 (영웅·하수인·주문·장신구·퀘스트·보상·변형물·시간왜곡·어둠의 선물) | 공식 사이트 카드 프록시 `hearthstone.blizzard.com/ko-kr/api/cards` | APK 동봉본으로 바로 뜨고, 주 1회(와이파이) 직접 갱신 |
| 문자열 카드 ID·영웅 능력·황금 버전·종족 이름 | HearthstoneJSON | 새 카드가 있을 때만 받는다 (1.8 MB) |
| 순위·점수 | 공식 리더보드 `.../api/community/leaderboardsData` | 내 순위 근처 1~9페이지만, 못 찾으면 전체 |
| 영웅·조합·카드 통계 | Firestone `static.zerotoheroes.com/api/bgs/...` | 6시간 캐시 |

---

## 앱 기능

| 탭 | 내용 |
|---|---|
| **내 기록** | 점수·순위·오늘 변화·시즌 최고, 점수/순위 그래프, 내 통계(판 수·평균 등수·TOP4·1위율·영웅별), 최근 판 목록(영웅·등수 입력이 필요한 판은 금색 테두리), 즐겨찾기 |
| **순위** | 아시아/유럽/미주 × 1인/듀오, 현재 + 지난 3시즌(이름은 "14시즌"처럼 게임 표기), 초성 검색, 100/500/1000위 컷 선, 즐겨찾기 별, 내 위치로 |
| **메타** | 영웅 티어(같은 표본 평균 대비 S~D), 평균 등수·픽률·1위율·등수 분포, MMR 구간(전체~상위 1%)·기간. 영웅 상세: 라운드별 전투 승률, 턴별 스탯, 로비 종족별 영향, 내 기록. 조합: 평균 등수·1위율·핵심 카드·운영 팁 (표본 적은 조합은 아래로) |
| **도감** | 종류 탭, 등급 1~7, 종족, 1인/듀오, 초성 검색. 상세: 황금 버전, 영웅 능력·버디, Firestone '플레이한 판 평균 등수' |
| **설정** | 배틀태그 관리, 점수 확인 주기(끔/15/30/60분), 알림, 폰 실시간 감지, 도감 갱신, 피드 주소, 출처 |

### 배틀태그로 전적 받기 (리더보드 밖이어도)

공개 API 로 배틀태그 전적을 주는 곳은 **리더보드 등재자(8,000점+)만** 다룬다 (hsbg.win, wallii.gg 등, 2026-12-07 확인).
그래서 내 판은 내 PC 에서 만들어 올린다:

1. PC 에이전트가 하스스톤 로그(보드·로비·종족) + **HDT 기록(판별 MMR 전후, 정확한 등수)**을 합친다
2. `pc_agent/config.json` 의 `publish` 배틀태그 판을 `data/players/<이름-숫자>.json` 으로 이 저장소에 push (상대 이름은 빼고)
3. 앱에 `이름#숫자` 로 등록하면 `raw.githubusercontent.com/.../data/players/DarkThorn-31181.json` 을 어디서든 받는다

2026-12-07 기준 DarkThorn#31181: 644판 (MMR 641판, 보드·로비 8판, 등수 8판). 다른 계정(같은 PC 의 가족 등) 판은 올리지 않는다.

### PC 연동: 방금 판 기록 (영웅·등수·최종 보드·로비)

공개 API 에는 판별 기록이 없다. 대신 PC 하스스톤이 남기는 `Logs/Hearthstone_*/Power.log` 에 다 있다
(`%LOCALAPPDATA%\Blizzard\Hearthstone\log.config` 의 `[Power] FilePrinting=true` 필요, HDT·Firestone 을 쓰면 이미 켜져 있다).

| 로그에서 뽑는 것 | 근거 |
|---|---|
| 내 배틀태그 (`#숫자` 포함) | `PlayerName=DarkThorn#31181` |
| 영웅, 최종 등수 | 내 플레이어 HERO_ENTITY, 그 영웅의 마지막 PLAYER_LEADERBOARD_PLACE |
| 최종 보드 7장 (공격력·체력·황금) | 마지막 전투 시작(BOARD_VISUAL_STATE=2) 때 내 PLAY 구역 |
| 로비 8명 영웅·순위·상대 이름 | 영웅 엔티티들의 PLAYER_LEADERBOARD_PLACE, 전투 때 밥 엔티티 이름 |
| 로비 종족 5개, 라운드, 선술집 단계, 장신구 | 풀 하수인 CARDRACE, GameEntity TURN 등 |
| 점수(MMR) | 로그에는 없다. **HDT 의 `DefaultDeckStats.xml`·`BgsLastGames.xml` 에서 판별 전후를 가져온다** (`pc_agent/hdt_reader.py`) |

쓰는 법:
1. PC 에서 `pc_agent\start_agent.bat` 실행 (또는 `install_startup.ps1` 로 로그인할 때 자동 실행). 처음에 Windows 방화벽이 물으면 '개인 네트워크' 허용
2. 창에 나오는 `http://192.168.x.x:8765` 를 앱 **설정 > PC 연동 주소**에 넣고 '저장하고 받기'
3. 앱을 열 때·새로고침·주기 확인 때마다 받는다. 같은 와이파이에서만 닿는다 (밖에서는 조용히 실패하고 집에 오면 받는다)

판 기록은 PC `%LOCALAPPDATA%\hs-bg-agent\matches.json` 에도 쌓인다(하스스톤이 오래된 로그 폴더를 지워도 남는다).
브라우저로 `http://localhost:8765` 를 열면 PC 에서도 목록을 볼 수 있다. 리더보드 점수 변화가 같은 때(판 끝 후 90분 안) 잡히면 한 줄로 합쳐진다.

### 판이 기록되는 방식 (리더보드 점수)

1. `ScoreWatchWorker` 가 주기(기본 30분)마다 내 이름을 리더보드에서 찾는다. 직전 순위 페이지부터 위아래로 넓혀 본다.
2. 점수가 바뀌었으면 판 기록 하나를 만들고 알림을 띄운다: **"전장 점수 +185 · 10,285점 · 아시아 1인 74위 — 눌러서 영웅·등수 기록"**
3. 알림을 누르면 영웅(초성 검색, 최근 고른 영웅이 앞)과 등수 1~8을 고르는 시트가 열린다. 확인 사이에 여러 판을 했으면 판 수를 늘린다.
4. 폰에서 하스스톤을 하면 '실시간 감지'를 켤 수 있다. 하스스톤이 뒤로 가면 20초 뒤, 하는 동안은 6분마다 확인한다(사용 기록 접근 권한 필요).

PC 에서 해도 2번 주기 확인으로 기록된다. 리더보드 밖(AP 지난 시즌 기준 8,000점 미만)이면 점수를 찾을 수 없으므로 판을 직접 추가한다.

### 알아 둘 한계

- 리더보드에는 `#1234` 가 없다. 같은 이름이 여럿이면(AP 시즌19: 82개 이름) 등록 때 고르고, 이후로는 직전 점수와 가장 가까운 줄을 같은 사람으로 본다.
- 확인 주기 사이의 여러 판은 한 줄로 합쳐진다.
- 메타 수치는 Firestone 사용자 표본이다. 평균 등수의 판수 가중 평균이 4.5 가 아니라 약 3.9 라서 등급은 그 평균 대비로 매긴다.
- 비공개 엔드포인트라 블리자드가 경로를 바꾸면 멈출 수 있다. `python tools/probe_endpoints.py docs/research/<날짜>` 로 먼저 확인한다.
- 안드로이드 하스스톤 패키지명(`com.blizzard.wtcg.hearthstone`)은 실기기에서 아직 확인하지 않았다. 설정 화면에 설치 여부가 표시된다.

---

## 빌드와 설치

JDK 17, Android SDK 35 (`android/local.properties` 의 `sdk.dir`).

```powershell
cd android
$env:JAVA_HOME='C:\Android\jdk-17.0.19+10'
C:\Android\gradle\gradle-8.11.1\bin\gradle.bat :app:assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
C:\Android\gradle\gradle-8.11.1\bin\gradle.bat :app:testDebugUnitTest     # 단위 테스트 25개
adb install -r app\build\outputs\apk\debug\app-debug.apk
```

단위 테스트는 **실제 동봉 도감과 2026-12-06 에 받은 실제 응답**(리더보드 페이지, 수집기 latest.json, Firestone 영웅·조합)을 읽는다.
원본 스키마가 바뀌면 테스트가 먼저 깨진다. 실측에서 본 이상 응답(잘린 페이지네이션, 점수 역전)을 거부하는지도 검사한다.

### 도감 동봉본 다시 만들기

```bash
python collector/fetch_cards.py                  # data/cards.json
python collector/verify.py
copy data\cards.json android\app\src\main\assets\cards.json
```

앱은 주 1회 스스로 갱신하므로 패치 때마다 다시 빌드할 필요는 없다.

---

## 확인한 것 (2026-12-06, 에뮬레이터 Android 15)

- 등록: `Willow#1234` → AP 1인 74위 10,285점으로 찾음 (17페이지 받음)
- 점수 변화 감지: 저장 점수를 10,100 으로 바꾸고 새로고침 → +185 판 기록 생성, 알림 표시, 알림으로 입력 시트 열림
- 실제 변화: 같은 세션 중 그 플레이어가 한 판 더 해 10,517점 65위로 바뀐 것을 자동으로 기록
- 지난 시즌 전체 받기: AP 14시즌 4,991명 (수집기 실측과 같음)
- 도감 직접 갱신: 앱이 만든 도감이 수집기 결과와 종류별 개수까지 같음 (1,105장)
- 메타: Firestone 영웅 117명 전원, 조합 공략 카드 전부가 한국어 도감과 연결됨
- PC 연동: 이 PC 로그 6세션(11/22~12/6)에서 전장 9판 추출 (세션당 1~2초). 앱에서 최근 판 목록·최종 보드·로비 표시 확인

---

블리자드 엔터테인먼트가 보증하거나 후원하는 앱이 아니다. 카드 데이터와 이미지의 저작권은 블리자드에 있다.
메타 통계는 Firestone(Zero to Heroes)의 공개 데이터를 개인·비상업 용도로만 쓴다. 배포하지 않는다.
