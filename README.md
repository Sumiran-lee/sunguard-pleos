# SunScreen

**햇빛보다 한발 앞서는 드라이빙의 미래**

현대자동차그룹의 차량 소프트웨어 플랫폼 **Pleos**(Pleos Connect) 위에서 동작하는 차량용 앱입니다.
경로 · 시간 · 지형 · 건물 · 차종 · 탑승자 위치를 함께 계산해 햇빛이 언제, 어느 창으로, 누구에게 들어올지 미리 알려 주고,
Pleos Vehicle SDK로 뒷좌석 전동 블라인드와 스마트 비전 루프를 직접 제어합니다.

<p align="center">
  <a href="https://youtu.be/LFDOmX7Khew"><img src="screenshots/00_demo_video.jpg" width="100%" alt="SunScreen 시연 영상"></a>
  <br>
  <a href="https://youtu.be/LFDOmX7Khew"><b>▶ SunScreen 시연 영상 (YouTube)</b></a>
</p>

<p align="center">
  <img src="screenshots/01_cover.png" width="100%">
  <img src="screenshots/02_briefing.png" width="100%">
  <img src="screenshots/03_navigation.png" width="100%">
  <img src="screenshots/04_modeling.png" width="100%">
  <img src="screenshots/05_auto_control_v2.png" width="100%">
  <img src="screenshots/06_parking.png" width="100%">
</p>

## 주요 기능

- 출발 전: 경로별 눈부심 시간 비교, 출발 시각별 햇빛 그래프, 3D 차량·탑승자 햇빛 시뮬레이션
- 주행 중: 터널 출구·정면 눈부심·그늘 끝을 미리 알리는 음성 안내(선바이저 방향 포함), 햇빛을 보여 주는 3D 내비, 차량 내부 보기
- 자동 제어: Pleos Vehicle SDK로 뒷좌석 블라인드, 스마트 비전 루프(탑승자 머리 위 칸만), 터널 조명, 앰비언트 라이트(터널 출구 전 햇빛이 들어올 쪽) 제어
- 주차: 머무는 시간 동안 그늘이 가장 오래 가는 주차 자리와 주차 방향 추천

---

## APK

| 항목 | 내용 |
|---|---|
| 파일 | [`apk/Sunshine_SunScreen_release.apk`](apk/Sunshine_SunScreen_release.apk) |
| 빌드 | release (서명됨), versionName 1.0 |
| 패키지 | `com.example.hyundai_sun` |
| 최소 / 대상 SDK | Android 9 (API 28) / API 36 |

## 실행 방법

### Pleos Connect 에뮬레이터 (차량 모드 · 권장)
1. Android Studio Device Manager에서 Pleos Connect 에뮬레이터를 실행합니다.
2. APK를 설치합니다.
   ```bash
   adb -s emulator-5554 install apk/Sunshine_SunScreen_release.apk
   ```
3. 앱 목록에서 **SunScreen**을 실행합니다. 처음 실행 시 **차량 속도 권한**을 허용합니다.
4. 차량 데이터 입력: PC에서 에뮬레이터 콘솔을 엽니다.
   ```bash
   adb -s emulator-5554 forward tcp:8088 tcp:8088
   ```
   브라우저에서 `http://127.0.0.1:8088` → **Emulation Controls**
   - **Seat Occupancy**: 좌석별 탑승 (메인 화면 탑승자 표시, 블라인드·비전 루프 대상)
   - **Gear / Speed**: 기어 D, 속도 입력 → 주행 화면의 차가 그 속도로 이동
5. 메인 화면에서 경로를 고르고 **주행 시작**을 누릅니다.

### 태블릿 (화면 확인용)
APK를 설치해 실행하면 화면·3D·음성(녹음 파일)을 확인할 수 있습니다. 태블릿에는 차량 데이터가 없어 탑승자·속도는 **연결 대기** 상태로 표시됩니다.
차량(에뮬레이터)과 연결해 데이터를 받는 방법은 `tools/SEAT_CONNECTION.md`, `tools/connect_vehicle.ps1`을 참고하세요.

### 소스에서 빌드
```bash
./gradlew assembleDebug      # 디버그 APK
./gradlew assembleRelease    # 배포 APK (local.properties에 서명 정보 필요)
```

## 테스트 환경 및 필요한 설정

| 항목 | 내용 |
|---|---|
| 개발 도구 | Android Studio, Kotlin, JDK 17 |
| 차량 환경 | Pleos Connect 에뮬레이터 (아래) |
| 실기기 | Samsung Galaxy Tab S9 (화면·성능·음성 확인) |
| 권한 | 차량 속도(`android.car.permission.CAR_SPEED`), Pleos 좌석·창문·조명·TTS·내비 권한 (매니페스트에 선언) |

**`local.properties` 설정 (소스 빌드 시, 깃에는 올라가지 않음)**
```properties
mapTileUrl=https://api.maptiler.com/maps/dataviz-light/256/{z}/{x}/{y}.png?key=발급받은키   # 2D 경로 지도 타일 (없으면 경로만 표시)
tmapAppKey=발급받은키                                                                      # TMAP 예측 교통 (없으면 실시간/정체 없음 기준)
releaseStoreFile=...   # release 서명 (assembleRelease 시)
releaseStorePassword=...
releaseKeyAlias=...
releaseKeyPassword=...
```
배포 APK에는 위 키가 포함되어 있어 별도 설정 없이 실행됩니다.

## Pleos Connect 에뮬레이터 버전 · 화면 규격

| 항목 | 내용 |
|---|---|
| 에뮬레이터 | **Pleos Connect v2.1.0** (`pleos_car_emulator`, Android 14 / API 34, x86_64) |
| 화면 규격 | **2560 × 1440 px, 160 dpi** |
| 비고 | 큰 차량 화면에서는 태블릿과 같은 비율로 UI를 자동 확대합니다. 이 에뮬레이터 차는 스마트 비전 루프를 지원하지 않아 비전 루프는 화면 표시로 확인됩니다(블라인드는 SDK 제어 성공 확인). |

## 사용 SDK / API

| SDK / API | 버전 | 용도 |
|---|---|---|
| Pleos Vehicle SDK | 2.3.2 | 좌석 탑승, 창 블라인드, 스마트 글래스(비전 루프), 조명(전조등·미등), 앰비언트 라이트(터널 출구 전 햇빛 방향), 차대번호 |
| Pleos TextToSpeech SDK | 3.3.1 | 온디바이스 현대 음성 안내 |
| Pleos NaviHelper | 3.0.5 | 차량 내비 실시간 교통·소요 시간 |
| Android Automotive CarPropertyManager | — | 차량 속도 `PERF_VEHICLE_SPEED` |
| androidx.car.app | 1.7.0 | 안드로이드 오토 |

## 사용 데이터
- OpenStreetMap 도로·차로·터널 (ODbL)
- 국토교통부 GIS건물통합정보 / 브이월드 건물 높이
- Copernicus DEM GLO-30 지형 고도
- SK open API TMAP 예측 교통 (타임머신 길 안내)
- MapTiler 지도 타일 (© MapTiler © OpenStreetMap contributors)
- NOAA 태양 위치 알고리즘 (Jean Meeus) 으로 계산한 날짜·시각별 태양 고도·방위

## 폴더 구조
```
app/src/main/java/com/example/hyundai_sun/
  MainActivity, DrivingActivity, ParkingActivity   화면
  sun/        태양 위치 계산
  cabin/      차 안 햇빛, 블라인드·비전 루프 계획
  route/      경로 분석, 주행 예측, 음성 안내 사건
  parking/    주차 그늘 추천, 자동 주차 경로
  vehicle/    Pleos SDK 연동 (좌석·속도·블라인드·조명·음성)
  navi/       교통 (차량 내비, TMAP)
  model3d/    차량 3D 모델·렌더러
  ui/         화면 구성 요소, 3D 세계(ui/world)
  auto/       안드로이드 오토
app/src/main/assets/   경로·지형·건물·차량 모델·음성 데이터
tools/                 데이터 가공(Python)·시연 도구
apk/                   배포 APK
```
