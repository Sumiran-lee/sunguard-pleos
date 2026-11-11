# Hyundai_Sun 인수인계 (2026-11-07 기준)

다음 Claude에게: 이 파일을 먼저 끝까지 읽고 시작할 것.

## 0. 사용자 규칙 (반드시 지킬 것)
- **답은 무조건 한국어로, 짧고 직설적으로.** 영어로 답하면 화를 냄.
- 이모지 금지. 가짜 같거나 촌스러운 그림, 쓸데없는 문구 금지. 스타일은 테슬라처럼 흰 바탕에 깔끔하게.
- 큰 디자인 변경은 **시안(HTML 목업)을 먼저 보여주고** 허락받은 뒤 구현.
- "됐다"는 말은 실제 기기 캡처나 영상으로 확인한 다음에만.
- **비밀 값 출력 금지:**
  - API 키: local.properties의 `mapTileUrl`, `tmapAppKey`, `vworldKey`
  - 에뮬레이터 gRPC 토큰
  - 태블릿 PIN
  - VIN: 로그에는 길이만 남길 것
- APK를 남에게 공유하지 말 것.
- 태블릿 화면을 캡처하기 전에는 먼저 물어보고, 우리 앱이 화면 맨 앞에 있는지 확인할 것. 다른 앱이 떠 있으면 캡처하지 말 것.
- 사용자 PC에서 마우스 자동화 금지. 예전에 실수로 메일 작성 창을 연 적이 있음.
- git 저장소가 아님. 커밋이나 푸시는 요청받을 때만.
- 메모리 부족(16GB PC)으로 꺼진 백그라운드 작업은 요청 없이 다시 켜지 말 것.

## 1. 프로젝트 개요
- 현대·기아 Pleos 앱 공모전 출품작이고, 주제는 **해 눈부심 사전 예측과 예방**.
- 사용자가 메인 개발자이고, 팀원 한 명이 UI/UX를 맡음. 팀원은 에뮬레이터만 씀.
- 앱 구성:
  - **주행 전 화면(MainActivity):** 출발 시각과 경로별로 눈부심 시간을 비교함. 타임라인을 스크럽하면 차 안 좌석별 햇빛이 보이고, 출발 시각과 덜 눈부신 길을 추천함.
  - **주행 화면(DrivingActivity):** 3D 도로 화면, 지금 할 일 안내, 좌석 그림, 앞으로 20분 햇빛 예보를 보여줌.
- 범위:
  - 낮 눈부심만 다룸. 밤 기능(가로등, 전조등)은 빼기로 확정함.
  - 하늘은 항상 맑다고 가정함.
- 경로 4개(TRIP_ORDER): `yeouido_jamsil`, `gangneung_incheon`, `seoul_gangneung`, `seoul_daejeon`.
  - 실제 경로 파일 10개는 `app/src/main/assets/routes/*.json`에 있음.
  - `yeouido_local`(GPT가 만든 경로)은 뺐음. 파일은 스크래치패드로 옮겨 둠.

## 2. 기기 구성
- **같은 APK가 두 기기에서 돔.**
  - **에뮬레이터(Pleos AAOS):** `FEATURE_AUTOMOTIVE`가 있으면 차량 모드로 돔. Vehicle SDK와 CarSpeedSource를 쓰고, 포트 9000에서 RelayServer를 염.
  - **태블릿(갤럭시):** RelayClient로 데이터를 받아 화면만 그림. 태블릿에는 android.car 클래스가 없음. CarPropertyManager를 건드리면 `NoClassDefFoundError`가 나므로 FEATURE_AUTOMOTIVE를 먼저 확인해야 함.
- **연결 명령:**
  ```
  adb -s emulator-5554 forward tcp:9000 tcp:9000
  adb -s <태블릿> reverse tcp:9000 tcp:9000
  adb -s emulator-5554 forward tcp:8088 tcp:8088   # 차량 콘솔
  ```
  `connect-tablet.ps1`도 있음. 태블릿 시리얼은 `adb devices`로 확인(무선 adb-tls).
- **에뮬레이터 사용자 번호는 10.** 앱을 켤 때 `am start --user 10 -n com.example.hyundai_sun/.MainActivity`.
- Git Bash에서 /sdcard 경로를 쓸 때는 `MSYS_NO_PATHCONV=1`을 붙일 것.
- **에뮬레이터 안에서 `adb reboot` 금지.**
  - 차량 시뮬레이터가 망가짐(503 에러, bridge_ready=false).
  - 재시작이 필요하면 사용자에게 Android Studio에서 Cold Boot를 해 달라고 할 것.
- **에뮬레이터에서는 MainActivity를 켤 것.**
  - GPT가 만든 `tools/connect_vehicle.ps1`의 BridgeMode는 debug 전용 VehicleBridgeActivity를 켬.
  - 그 화면에는 실시간 교통이 없음.

## 3. 차량 콘솔 (속도와 탑승자 조작)
- 브라우저 주소는 http://127.0.0.1:8088/ (8088 포워드가 필요함). 이름은 "Pleos Connect Virtual Console".
- **동승자 태우기:** Emulation Controls → Seat Occupancy → Empty/Occupied.
- **HTTP 엔드포인트:**
  - `POST /browser/session?client=X`: 하트비트. 3초 안에 다시 보내지 않으면 비활성이 됨.
  - `PUT /vehicle/gear?gear=Drive|Park`: 기어 변경.
  - `PUT /vehicle/controls?speed=N&accelerator=0&brake=0`: 속도 지정.
  - `GET /vehicle/state`: 상태 확인. bridge_ready와 dds_ready 값을 볼 것.
- 가속 페달을 놓으면 속도가 물리 시뮬레이션대로 줄어듦. 속도를 유지하려면 2초마다 다시 보내야 함.
- **스크립트:**
  - 스크래치패드의 `speed.py`: `python speed.py 110 60`이면 110 km/h로 60초 달린 뒤 P로 바꿈.
  - GPT가 만든 `tools/drive_console.py`, `tools/start_drive_demo.ps1`도 있음.

## 4. 데이터 출처
| 항목 | 출처 |
|---|---|
| 속도 | 콘솔 값을 AAOS 표준 `CarPropertyManager`의 `PERF_VEHICLE_SPEED`로 읽음 (`vehicle/CarSpeedSource.kt`). Pleos SDK에는 속도가 없음 |
| 좌석 탑승·벨트·기어·VIN·실내 온도 | Pleos Vehicle SDK 2.3.2 (`vehicle/PleosVehicleSource.kt`) |
| 창문·블라인드·도어 | Vehicle SDK. 테스트 메뉴에서만 씀 |
| 실시간 교통·정체 구간 | NaviHelper SDK 3.0.5 (`navi/NaviTrafficSource.kt`) |
| 예상 교통·소요시간·경로 모양 | TMAP API (`navi/TmapPredictionSource.kt`, `tools/build_route.py`) |
| 지도 타일 | MapTiler + OpenStreetMap (osmdroid, `ui/RouteMapView.kt`) |
| 건물 | 국토부 브이월드 (`tools/buildings.py`) |
| 지형·산 그늘 | Copernicus DEM (`tools/terrain.py`, `route/Horizon.kt`) |
| VIN → 차종 | NHTSA vPIC (`vehicle/VinModel.kt`) |
| 해 위치 | 직접 계산 (`sun/SolarCalculator.kt`) |
| TextToSpeech 3.3.1 | 라이브러리만 넣어 두고 아직 안 씀 |

**NaviHelper 주의점**
- 이 SDK는 내비 앱을 대신 조작하는 방식임. 제공 앱 `ai.umos.maps.android.navigation.app`이 켜져 있어야 함.
- 에뮬레이터를 재부팅한 뒤에는 이 앱을 직접 켜야 함:
  `am start --user 10 -n ai.umos.maps.android.navigation.app/.MainActivity`
- 에뮬레이터 GPS가 판교에 고정돼 있음(NMEA 체크섬 버그). 그래서 `requestRouteWithWaypoints`(출발→중간→도착)로 경로를 요청하고 시간과 정체 정보만 읽은 뒤 경로를 취소함.
- 실시간 값은 측정 시각 ±30분 안의 출발에만 씀.
- **아직 확인 못 한 것:** 콜드부트 후 실시간 교통이 다시 들어오는지. 마지막으로 봤을 때는 모든 경로가 "no answer in CHECKING"이었고, 지금 화면의 교통은 TMAP 예상값만 쓰고 있음.
- TBTInfo(회전 안내)와 CurrentLocationInfo는 SDK에 있지만 아직 안 씀.

## 5. 이번 세션에서 만든 주행 화면
- **시안:** https://claude.ai/artifact/MLYMRQuFuBKriqBxnS1wnV
  - 사용자가 GPT 시안보다 낫다고 승인함.
  - 원본 HTML은 스크래치패드의 `mockup_trip/drive.html`.
- **새 파일**
  - `route/DriveForecast.kt`
    - 지금 위치와 시각을 받아 앞 20분을 10초 간격으로 분류함.
    - 분류 종류: FRONT(정면 눈부심), AHEAD(앞유리 햇빛), LEFT, RIGHT, SHADE, TUNNEL, CLEAR, NIGHT, ARRIVED.
    - 분류 순서: 터널 → 해 짐 → 그늘(shadeAt) → 운전석 GLARE → 탑승 좌석 중 햇빛 받는 첫 좌석의 창 방향.
    - 45초보다 짧은 구간은 합침(MIN_SPAN_S). FRONT는 한 샘플짜리일 때만 합침.
    - 안내 문구:
      - 지금 구간이 30초보다 짧으면 건너뜀(SKIP_S).
      - 90초 안에 정면 눈부심이 오면 "N초 뒤 정면 눈부심".
      - 터널 안이면 "터널 나가면 바로 정면 눈부심".
      - 동승석이 비면 "동승석 선바이저를 오른쪽 창으로" 같은 안내.
    - 뒷좌석 비율은 햇빛이 180초 이상이고 좌우 차이가 20%p 이상일 때만 보여줌.
    - 각 거리의 시각 = 지금 시각 + (그 거리까지 예정 소요시간 − 지금까지 예정 소요시간).
  - `ui/DriveSceneView.kt`
    - 캔버스로 그리는 3D 장면: 실제 경로 리본, 차선, 가드레일, 능선, 해와 빛번짐, 건물, 터널 입구·내부·출구 빛.
    - 카메라 값: focal=w*0.52, HORIZON=0.36, CAR_Y=0.9, BACK=18.
    - 터널 안 벽 높이는 camH+5로 함. 카메라가 천장 위로 올라가는 문제를 막기 위해서임.
    - 출구 빛은 벽보다 나중에 그려야 가려지지 않음.
    - 도로를 덮거나 카메라에 너무 가까운 건물은 빼고 그림.
  - `ui/CabinTopView.kt`: 위에서 본 차. 좌석 색은 GLARE #E8731A, DIRECT #F3AC45, 그늘 #C9D0DA이고, 빈 좌석은 점선, 해 방향은 화살표로 표시함.
  - `ui/AheadBarView.kt`: 20분 색 띠.
  - `res/layout/activity_driving.xml`, drawable `bg_drive_*`, `ic_drive_*`, `ic_turn_*`, 그리고 `values/`와 `values-sw600dp/`의 `drive_*` dimens.
  - 테스트: `test/.../route/DriveForecastTest.kt`
- **DrivingActivity.kt (새로 작성)**
  - 받는 값(extras): `route_id`, departure, start_m, `start_clock_ms`, vehicle, occupied.
  - 속도는 RelayClient에서 받음. 에뮬레이터에서는 CarSpeedSource도 씀.
  - 50ms마다 화면을 다시 그리고, 예보는 1초나 25m마다 갱신함.
  - 회전 안내는 경로 모양으로 계산함(70m 안에서 40° 넘게 꺾이는 곳, 3km 앞까지). **내비 TBT가 아님.**
- **MainActivity.kt 수정**
  - 출발 버튼이 위 값들을 넘기고, 타임라인 위치의 시각(`start_clock_ms`)도 같이 넘김.
  - 종료 후 크래시를 막는 코드 추가: `render()` 첫 줄에서 isDestroyed 확인, 요약 콜백에서 isDestroyed 확인, `requestChart`에서 worker.isShutdown 확인.
- **고친 버그:** 태블릿 NoClassDefFoundError, 건물이 도로를 덮음, 20분 띠가 자잘하게 쪼개짐, 해가 화면 밖에 나감, 터널 카메라 위치, 안내 문구 깜빡임, 앞 해를 "오른쪽 창"이라고 부름.
- **확인한 것:**
  - 태블릿에서 다섯 상태를 확인함: 곧 정면 눈부심, 왼쪽 햇빛, 앞유리 햇빛, 터널, 그늘.
  - 110 km/h 영상(터널→출구)을 녹화해서 사용자에게 보냄.
  - 단위 테스트는 전부 통과함.

## 6. 빌드와 테스트
```
./gradlew :app:assembleDebug
./gradlew :app:testDebugUnitTest
adb -s <기기> install -r app/build/outputs/apk/debug/app-debug.apk
```
- 지도 타일이 나오려면 local.properties에 `mapTileUrl`이 있어야 함. 키는 git에 없음.
- 이번 세션에서 만든 스크래치패드 도구:
  - `cap.sh`: 우리 앱이 맨 앞일 때만 태블릿을 캡처함.
  - `speed.py`: 속도 주입.
  - `drive_demo.mp4`: 녹화 영상.
  - 위치: `C:\Users\user\AppData\Local\Temp\claude\C--Users-user-AndroidStudioProjects-Hyundai-Sun\d101ddaf-edab-45b1-8ef2-f3acb771b3af\scratchpad\`. 임시 폴더라 지워질 수 있음.

## 7. 남은 일 (모두 사용자 허락 후 진행)
1. 콜드부트 후 실시간 교통(NaviHelper)이 다시 들어오는지 확인.
2. 음성 안내(TTS): 정면 눈부심 직전, 터널 출구, 눈부심과 정체가 겹칠 때.
3. 내비 SDK의 실제 위치와 TBT 회전 안내로 경로 모양 추정을 대체.
4. 눈부심 구간에서 블라인드 자동 제어.
5. 정면 눈부심 구간 데모 영상.
6. 출품 전 테스트 메뉴(창문, 도어, 블라인드) 제거.
7. 메모리 파일(project-sun-glare-app.md)에 "Vehicle SDK에 속도 없음, 속도는 위치로 추정"이라고 적혀 있는데 옛날 정보임. 지금은 CarPropertyManager로 실제 속도를 받음.

## 8. 폴더 안내
- `app/src/main/java/com/example/hyundai_sun/`
  - `route/`: 경로, 해·그늘 분석, 예보
  - `cabin/`: 차종 형상, 좌석별 햇빛 모델
  - `navi/`: 교통
  - `vehicle/`: 차량 데이터
  - `ui/`: 커스텀 뷰
- `app/src/debug/`: GPT가 만든 진단용 Activity(VehicleBridge, ShadeAudit, BlindProbe, VehicleProbe). 출품용이 아님.
- `tools/`: 경로, 건물, 지형 데이터를 만드는 파이썬 스크립트와 GPT가 만든 데모 스크립트. `DRIVING_DEMO.md`, `SEAT_CONNECTION.md` 참고.
- `design-backups/`, `design-previews/`: 예전 디자인 자료.
