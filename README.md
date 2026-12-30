# 버스 도착 알림 (BusArrival)

경기버스정보 실시간 도착 정보를 보고, 출퇴근 시간대에 버스가 도착하기 전에 휴대폰 알림을 보내 주는 간단한 안드로이드 앱입니다.

- 노선 번호로 노선 검색 (경기버스정보)
- 방향과 정류장을 골라 설정합니다 (기점 방면 / 회차점 방면)
- 출퇴근 시간대 지정 (요일 + 시작/끝 시간)
- 도착 알림 기준을 30·20·15·10·5분 중에서 여러 개 골라 켜고 끌 수 있음
- 설정을 여러 개 저장할 수 있음 (집 앞, 회사 앞 등)
- 정류장에서 2km 넘게 벗어나면 그날 알림을 자동으로 끔 (위치 권한 필요)
- 지금 위치에서 가장 가까운 설정을 앞에 보여 주고, 2km 밖이면 도착 정보 대신 거리 안내를 보여 줌
- 큰 글씨 도착판, 다다음 버스, 빈자리 표시

## 데이터

도착 정보는 경기버스정보 공개 주소(`https://www.gbis.go.kr/gbis2014/schBusAPI.action`)에서 받아 옵니다. 로그인이나 키가 필요 없습니다.

## 배포

`v1.2.3` 형식의 태그를 푸시하면 GitHub Actions 가 서명된 릴리스 APK 를 만들어 GitHub Release 에 올립니다.

- APK 이름: `BusArrival-<버전>-release.apk`
- 서명 키는 GitHub Actions Secrets(`BUSARRIVAL_KEYSTORE_BASE64`·`BUSARRIVAL_KEYSTORE_PASSWORD`·`BUSARRIVAL_KEY_PASSWORD`)에만 있고 저장소에는 없습니다.
