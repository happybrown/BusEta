# 버스 도착 알림 (BusArrival)

경기버스정보 실시간 도착 정보를 보고, 출퇴근 시간대에 버스가 도착하기 전에 휴대폰 알림을 보내 주는 간단한 안드로이드 앱입니다.

- 노선 번호로 노선 검색 (경기버스정보)
- 처음 실행하면 노선 번호를 입력해 검색하고, 방향과 정류장을 골라 설정합니다
- 방향 선택 (기점 방면 / 회차점 방면)
- 정류장 선택
- 출퇴근 시간대 지정 (요일 + 시작/끝 시간)
- 도착 알림 기준을 30·20·15·10·5분 중에서 여러 개 골라 켜고 끌 수 있음
- 큰 글씨 도착판, 다다음 버스, 빈자리 표시

## 데이터

도착 정보는 경기버스정보 공개 주소(`https://www.gbis.go.kr/gbis2014/schBusAPI.action`)에서 받아 옵니다. 로그인이나 키가 필요 없습니다.

## 배포

`v1.2.3` 형식의 태그를 푸시하면 GitHub Actions 가 서명된 릴리스 APK 를 만들어 GitHub Release 에 올립니다.

- APK 이름: `BusArrival-<버전>-release.apk`
- 서명 키는 GitHub Actions Secrets(`BUSARRIVAL_KEYSTORE_BASE64`·`BUSARRIVAL_KEYSTORE_PASSWORD`·`BUSARRIVAL_KEY_PASSWORD`)에만 있고 저장소에는 없습니다.
