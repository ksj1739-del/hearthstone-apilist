# 응답 샘플 목록

`tools/probe_endpoints.py` 가 2026-12-06 에 받은 응답이다. 64KB 이하는 원본 그대로, 더 큰 JSON 은 구조 골격
(`.shape.json`: 키 30개, 배열 앞 2개, 긴 문자열 200자)만 남겼다. 원본이 필요하면 스크립트를 다시 돌린다.

## 원본 그대로 20개

- `cards_official/bg_anomaly.json` — 3.5 KB
- `cards_official/bg_darkGift.json` — 3.0 KB
- `cards_official/bg_hero.json` — 3.8 KB
- `cards_official/bg_minion.json` — 3.8 KB
- `cards_official/bg_quest.json` — 3.5 KB
- `cards_official/bg_reward.json` — 3.5 KB
- `cards_official/bg_spell.json` — 3.3 KB
- `cards_official/bg_timewarp.json` — 3.0 KB
- `cards_official/bg_trinket.json` — 3.3 KB
- `firestone/bgs-comps-strategies.json` — 51.2 KB
- `firestone/hero-stats-v3__mmr-100__last-patch__dark-gift-picks.json` — 23.5 KB
- `hearthstonejson/bg_examples.json` — 1.7 KB
- `hsreplay/analytics__query__battlegrounds_data_volume_manifest.json` — 0.9 KB
- `hsreplay/battlegrounds__comp_guides.json` — 15.1 KB
- `hsreplay/battlegrounds__compositions.json` — 2.1 KB
- `hsreplay/battlegrounds__heroes__free.json` — 8.3 KB
- `hsreplay/battlegrounds__meta_periods.json` — 0.5 KB
- `hsreplay/battlegrounds__meta_periods__live.json` — 33.2 KB
- `hsreplay/battlegrounds__timewarped__free.json` — 26.2 KB
- `hsreplay/streams__battlegrounds.json` — 8.4 KB

## 구조 골격 9개

- `firestone/card-rules.shape.json` — 골격 5.3 KB
- `firestone/card-stats__mmr-100__last-patch__overview-from-hourly.shape.json` — 골격 1.3 KB
- `firestone/comp-stats__last-patch__overview-v3.shape.json` — 골격 3.1 KB
- `firestone/hero-stats-v3__mmr-100__last-patch__overview-from-hourly.shape.json` — 골격 3.7 KB
- `firestone/hero-stats-v3__mmr-100__last-patch__tavern-board-stats.shape.json` — 골격 32.0 KB
- `firestone/hero-stats-v3__mmr-100__last-patch__tavern-stats.shape.json` — 골격 19.9 KB
- `hearthstonejson/cards_koKR.shape.json` — 골격 0.5 KB
- `hsreplay/analytics__query__battlegrounds_combat_winrate_by_hero.shape.json` — 골격 7.2 KB
- `leaderboard/ap_battlegrounds_current_page1.shape.json` — 골격 76.1 KB

> 공개 저장소에는 `firestone/`, `hsreplay/` 샘플이 없다. 두 서비스 약관이 데이터 재배포를 금지해서 로컬에만 둔다. 필요하면 `python tools/probe_endpoints.py docs/research/<날짜> firestone,hsreplay` 로 다시 받는다.
