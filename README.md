# 버스에타 (BusEta)

경기버스정보 실시간 도착 정보를 보고, 출퇴근 시간대에 버스가 도착하기 전에 휴대폰 알림을 보내 주는 안드로이드 앱입니다.
예전 이름은 `버스 도착 알림 (BusArrival)`이며, 기존 설치와 설정은 새 버전으로 그대로 이어집니다.

## 기능

**도착판**
- 지금 위치에서 가장 가까운(또는 고정 ★한) 정류장의 다음 버스 도착 시간을 큰 숫자(`tnum`)로 보여 줌
- 색 구분 긴급 표시: 곧 도착 / 5분 이내 / 여유
- 경기버스정보 노선 유형 배지: 광역 / 직행 / 시내 / 마을 (실제 `routeTypeCd` 기준)
- **빈좌석 수를 도착 시간 옆의 큰 배지로 강조**: `만석 · 0석`(코랄 레드) / `1~5석 남음`(앰버) / `여유 6석↑`(에메랄드 틸). 경기버스정보가 좌석 수를 주지 않으면(`-1`) `좌석 정보 없음`으로 표시하고 수를 지어내지 않음. 차량번호(`plateNo`)는 도착 카드·다다음 버스·위젯·알림에서 뺌
- **노선색 반투명 버스 배경**: 실제 `routeTypeCd` 로 노선색을 골라 도착 카드·다다음 버스 카드·위젯 뒤에 반투명 버스 실루엣을 깖 (광역·직행좌석 = 빨간 코치, 시내 = 청록 시내버스, 마을 = 앰버 시내버스, 유형 미상 = 오션블루 시내버스)
- 남은 정류장·현재 위치 정류장·막차, 다다음 버스 줄(빈좌석 배지 포함)
- 자동 새로고침 카운트다운(15/30/60초)과 당겨서 새로고침, 불러오는 중·오류(다시 시도)·빈 화면 상태
- 시스템 / 라이트 / 다크 테마(앱을 켜는 즉시 적용), 엣지투엣지 + 시스템 바 여백 처리

**출퇴근 편의**
- 정류장 카드별 켜기/끄기, ★ 고정(도착판·위젯 맨 앞), ▲▼ 순서 변경, 복제, 삭제
- **오늘만 건너뛰기** — 다음 날 자동으로 다시 켜짐
- **지금 1회 알림** — 운행 시간대가 아니어도 10·5·3·1분 전에 한 번만 알림 (45분 유효)
- 노선 검색 결과 실시간 표시, 방향 선택, 정류장 이름 검색, 요일 칩(월~일 + 평일/주말/매일), 시간 선택, 알림 기준 30·20·15·10·5·3·1분
- 알림·위치 권한 상태 카드와 바로 설정으로 이동
- 알림 권한·정확한 위치·백그라운드 위치 권한 안내

**새 기능**
- **홈 화면 위젯**: 고정한(없으면 가장 가까운) 정류장의 노선·도착 시간·빈좌석 배지(색 구분)·남은 정류장·기준 시각, 노선색 버스 배경, ↻ 갱신 버튼 (라이트/다크 자동)
- **전용 설정 화면**: 테마, 자동 새로고침 간격, 정류장 반경 자동 끄기(사용 안 함/1/2/3/5km), 알림 소리·진동, JSON 백업 내보내기·가져오기(추가/덮어쓰기)
- **알림 정리**: 제목에 도착 시간과 빈좌석 수(`5분 후 · 3석 남음`, `만석(0석)`)를 앞세우고, 본문에 좌석 안내·남은 정류장·다음 버스를 담은 알림과 `오늘 알림 끄기` / `새로고침` 동작 버튼
- **1회 알림** 및 백그라운드 작업은 WorkManager 로 시간대 안에서 1~3분 간격으로 확인

## 데이터

도착 정보는 경기버스정보 공개 주소(`https://www.gbis.go.kr/gbis2014/schBusAPI.action`)의 JSON 응답만 사용합니다. 로그인이나 키가 필요 없습니다. 응답이 HTML/XML 오류 페이지이거나 연결이 안 되면 앱은 오류 안내와 `다시 시도`를 보여 줍니다.

- `searchAllJson` — 노선 검색
- `searchRouteJson` — 노선 방향(`turnSeq`)과 경유 정류장
- `searchBusStationJson` — 정류소별 버스 도착 정보(`predictTime1/2`, `locationNo1/2`, `remainSeatCnt1/2`, `routeTypeCd` 등)

## 아이콘

런처 아이콘은 적응형 아이콘(옵션 3 — 앰버 골드 벨이 달린 글래스 익스프레스 버스)입니다.

- `app/src/main/res/drawable-nodpi/ic_launcher_fg_art.png` — 432×432 포그라운드(안전 영역 맞춤, 가장자리 그라데이션 연장)
- `app/src/main/res/mipmap-anydpi-v26/ic_launcher.xml`, `ic_launcher_round.xml` — 적응형 아이콘 정의
- `app/src/main/res/mipmap-{mdpi..xxxhdpi}/ic_launcher.png`, `ic_launcher_round.png` — 레거시 PNG
- 원본과 미리보기: `downloads/bus_alert_icons/bus04_alert_03_amber_bell.png`, `preview_bus04_alert_03_adaptive.png`
- 생성 스크립트: `tools/generate_icons.py`

## 빌드와 테스트

```bash
gradle testDebugUnitTest assembleDebug
```

단위 테스트는 `EtaLogic`, `SeatLogic`(빈좌석 긴급도·문구), `RouteVisuals`(노선색 버스 워터마크), `ScheduleLogic`(시간대·요일·오늘만 건너뛰기), `AlertLogic`(알림 기준 판단), `OneOffLogic`(1회 알림), 백업 JSON, 경기버스정보 응답 파싱을 다룹니다.

## 배포

`v1.2.3` 형식의 태그를 푸시하면 GitHub Actions 가 서명된 릴리스 APK 를 만들어 GitHub Release 에 올립니다.

- APK 이름: `BusEta-<버전>-release.apk`
- 서명 키는 GitHub Actions Secrets(`BUSARRIVAL_KEYSTORE_BASE64`·`BUSARRIVAL_KEYSTORE_PASSWORD`·`BUSARRIVAL_KEY_PASSWORD`)에만 있고 저장소에는 없습니다.
- `applicationId`(`com.happybrown.busarrival`)와 서명 환경변수 이름은 기존 설치와 서명 키를 그대로 쓰기 위해 유지합니다.
