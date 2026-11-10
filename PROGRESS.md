# 그랜저 업그레이드 진행 기록

이 파일은 작업이 중간에 끊겨도 다음 세션이 그대로 이어갈 수 있게 하는 기록이다.
이어서 할 때: 이 파일 -> `HANDOFF.md` §0(사용자 규칙) 순서로 읽고, 아래 체크리스트에서 체크 안 된 첫 단계부터 한다.
단계를 하나 끝낼 때마다 이 파일을 갱신한다.

## 사용자 지시 (2026-11-10, 원문 요지)

1. 프로젝트 완전 분석
2. 그래픽을 "리얼 테슬라 차량" 내부 UI급으로
3. 사용자 차량을 "2027 더 뉴 그랜저"로 확정. 외관·실내를 3D 모델링하고 UI(내비게이션, 차량 외부, 내부 그래픽) 전부에 공식 사이트 형상·색상 복제
   - https://www.hyundai.com/kr/ko/e/vehicles/the-new-grandeur/intro
4. 앱 정체성 "햇빛 방향 분석, 운전자 안내" 를 더 강한 특장점으로
5. "차량 시각 모드" 버튼: 이 시스템이 켜진 채(대시보드 화면에 이 앱이 떠 있는 채) 주행하는 차량 시뮬레이션
6. 모든 기능 정상 동작, 실수 없이
7. 5시간 리밋으로 끊겨도 이어갈 수 있게 준비

평소 규칙은 "큰 디자인 변경은 시안 먼저"지만 이번에는 사용자가 바로 구현을 지시했다. 그대로 구현하고, 답변에 이 점을 알린다.

## 빌드·검증

- 빌드+단위 테스트: `sh ./gradlew :app:assembleDebug :app:testDebugUnitTest --console=plain`
  (`./gradlew` 는 실행 권한이 없어 permission denied. chmod 하지 말고 `sh` 로 실행)
- 셸 cwd 가 바뀌는 일이 있으니 항상 `cd /Users/minb__m/Desktop/hyundai/sunguard-pleos &&` 로 시작
- APK: `app/build/outputs/apk/debug/app-debug.apk`
- 환경: Intel Mac, RAM 32GB. Android SDK `~/Library/Android/sdk`. AVD `Medium_Phone_API_37.0` (1080x2400, x86_64). 연결된 실기기 없음.
- 에뮬레이터에서는 FEATURE_AUTOMOTIVE 가 없어 태블릿 모드로 뜬다. 가로 화면으로 돌려서 확인.
- 기준선(작업 전): BUILD SUCCESSFUL, 단위 테스트 전부 통과.
- "됐다"는 캡처로 확인한 뒤에만 말한다. 캡처 못 했으면 못 했다고 쓴다.

## 단계 체크리스트

- [x] 0. 분석 + 기준선 빌드 확인
- [x] 1. 더 뉴 그랜저 기하(5인승, 내연기관) 를 기본·고정 차량으로. 스마트 비전 루프 6구역, 2열 도어커튼, 뒷유리 커튼 모델. 테스트 유지
- [x] 2. 절차적 3D 모델(외관+실내) `model3d` 패키지, 도장·내장 색상. JVM 미리보기 렌더로 참고 사진과 대조
- [ ] 3. GLES 렌더러(TextureView 기반) + 메인 차 안 햇빛 카드, 주행 화면 차, 탑뷰에 연결
- [ ] 4. 테슬라급 UI 다듬기(메인, 주행 화면)
- [ ] 5. 햇빛 안내 강화: 루프 구역·커튼·선바이저 권고, 광선 시각화, 단위 테스트
- [ ] 6. 차량 시각 모드: 버튼, 외부 추적 카메라 + 운전석 시점, 17인치 화면에 앱 실화면 텍스처
- [ ] 7. 에뮬레이터 실행·캡처 검증, HANDOFF.md 갱신

각 단계의 세부 진행은 아래 "진행 로그" 에 적는다.

## 결정 사항

- 차량 공식명은 "더 뉴 그랜저"(코드 GN11, 27FL). 앱 표기는 "더 뉴 그랜저".
- 내연기관(가솔린 2.5/3.5, LPG 3.5) -> `electric=false`.
- 치수: 사이트 소개 페이지에 제원이 없어 기존 카탈로그 값 5035/1880/1460/2895mm 를 쓴다.
- `VehicleCatalogTest` 는 ALL 의 모든 차에 "정오(고도 85도) = 운전자 SHADE" 를 요구한다.
  그랜저 기본 기하는 `glassRoof=false` 로 두고, 스마트 비전 루프는 별도 계층(구역별 투명/불투명)으로 모델링한다.
- 3D: 외부 모델 파일 없이 코틀린 코드로 메시를 만든다(측면 프로파일 + 평면 폭 곡선 로프트, 유리, 휠, 램프, 실내).
  이유: 라이선스 있는 모델을 쓸 수 없고, 오프라인 빌드가 가능해야 한다.
- 렌더러: GLSurfaceView 가 아니라 TextureView + 자체 렌더 스레드 + EGL14.
  이유: MainActivity 가 카드를 애니메이션·교체하고, 투명 오버레이가 필요하다.
- 주행 화면: 기존 Canvas `DriveSceneView` 위에 투명 3D 뷰를 올려 `drawCar` 를 대체.
- 차량 시각 모드: DrivingActivity 안의 전체 화면 GL 오버레이. 17인치 화면 텍스처는 `driveRoot.draw(Canvas(bitmap))` 주기 캡처.
  TextureView 자식은 소프트웨어 캔버스에 안 그려지므로 `textureView.getBitmap()` 으로 합성.
  속도 신호가 없으면 경로 노드의 계획 시각으로 속도를 시뮬레이션.
- 서브에이전트/워크플로는 쓰지 않는다. 커밋은 요청 전까지 하지 않는다.

## 참고 자료

- 저장소 안 영구 사본: `design-previews/grandeur-ref/`
  - `site/*.jpg` 공식 사이트 디자인·실내 사진 19장
  - `vr360/WBP_0xx.png` 360도 외관(아티스널 버건디 펄) 15프레임, `vr360/{색상}_001.png` 색상별 정면 3/4
  - `vr_sheet.png`, `colors_sheet.png` 한눈에 보는 시트
- 원본 URL 패턴(브라우저 UA 로 curl):
  - 360: `https://www.hyundai.com/contents/vr360/GN11/exterior/{COLOR}/{001..061}.png` (940x515, 알파). 001 정면 3/4, 009~013 측면, 025 후면
  - 사진: `https://www.hyundai.com/static/images/model/grandeur/27fl/{name}.jpg`
- 외장색 코드: WBP 아티스널 버건디 펄, W6H 세레니티 화이트 펄, T4A 에어로 실버 메탈릭, NY9 트랜스미션 블루 펄,
  T2G 녹턴 그레이 메탈릭, XB9 바이오필릭 블루 펄, A2B 어비스 블랙 펄, M7D 트랜스미션 블루 매트,
  T9M 녹턴 그레이 매트, WBM 아티스널 버건디 매트. 블랙 잉크: A2B-K, W6H-K
- 내장: 캘리그래피 브라운 원톤 / 버건디 원톤 / 인디고+브라운 투톤 / 블랙 모노톤
- 앰비언트: White #E5F2FA, Beige #F4E8E8, Sky Blue #B7E3FC, Blue #188EFC, Mint #04C7C1, Green #7DD715,
  Orange #FEA912, Red #EA3E3E, Pink #BB0FED, Purple #8A25FD
- 햇빛 관련 실차 사양: 스마트 비전 루프(6구역 투명/불투명 전환, 플레오스 커넥트에서 조작), 2열 전동식 도어커튼,
  뒷면 전동식 커튼, 와이드 선바이저 미러
- 실내: 플레오스 커넥트 17인치 디스플레이, 9.9인치 슬림 디스플레이, 더블 D컷 스티어링 휠, 칼럼식 전자 변속 레버,
  양문형 콘솔 암레스트, HUD
- 외관: 심리스 호라이즌 램프(전폭 DRL), 풀 LED 멀티셀 헤드램프, 파라메트릭 그릴, 오토 플러시 도어 핸들,
  프레임리스 도어, 전폭 슬림 리어 램프, 히든 안테나, 터빈 멀티 스포크 휠, 패스트백 루프 + 오페라 윈도

## 코드 지도 (분석 요약)

- 패키지 `com.example.hyundai_sun`, 모듈 `:app`, View 시스템 + 커스텀 Canvas 뷰(Compose 없음)
- 좌표계(`cabin/VehicleGeometry.kt`): x 앞(+), y 왼쪽(+), z 위(+), 미터. x=0 은 1열 눈 위치, z=0 지면
- `cabin/CabinSunModel.kt`: 눈에서 해 방향 광선 -> 나가는 면 -> 창/차체. `evaluate(...)` -> `CabinSun`
- `route/DriveForecast.kt`: 주행 중 스냅샷(`DriveSnapshot`: kind, advice, spans, road, events...)
- `ui/CabinView.kt`: 메인 "햇빛 시뮬레이션" 카드(Canvas, 937줄). `bind(...)`, `setRoad(...)`, `onSeatTap`
- `ui/DriveSceneView.kt`: 주행 화면 의사 3D 도로(Canvas). `drawCar` 가 교체 대상
- `ui/CabinTopView.kt`: 주행 화면 탑뷰. `seatColor` 등 companion 을 다른 곳에서 씀
- `MainActivity.kt`(1380줄): 기본 차량 `VehicleGeometries.IONIQ_5`, 차량 선택기, 주행 시작 extras
- `DrivingActivity.kt`(526줄): 50ms 틱, `SpeedRoutePlayback.advance`, 1초/25m 마다 예보 스냅샷
- 차량 모드/태블릿 모드가 같은 APK. FEATURE_AUTOMOTIVE 확인 없이 android.car 클래스 건드리지 말 것

## 진행 로그

- 2026-11-10: 분석, 기준선 빌드·테스트 확인, 참고 사진 저장, 이 파일 작성.
- 2026-11-10 1단계 완료 (단위 테스트 통과):
  - `cabin/VehicleGeometry.kt`: `RoofZone`(6구역, 3행×2열 가정), `RoofGlass`, `Curtain`, `SunShades`, `GRANDEUR` 를 실측 기하로 교체(이름 "더 뉴 그랜저"), `DEFAULT`
  - `cabin/CabinSunModel.kt`: `evaluate(..., shades)`, `roofZoneToward`. 기본 `SunShades.NONE` 은 루프 전체 불투명·커튼 열림
  - `cabin/SunCare.kt`: `SunCareAdvisor.plan(...)` -> `SunCarePlan(roofBlock, curtains, driverVisor, passengerVisor, actions)`, `plan.shades`
  - 테스트 `cabin/GrandeurSunCareTest.kt`
  - `MainActivity.geometry`, `DrivingActivity.geometry`, `CabinView` 기본 차량을 GRANDEUR 로 고정. VIN 으로 차종 바꾸는 호출은 뺐다(`resolveVehicle` 함수는 남아 있으나 안 부름)
  - `MainActivity.paint`(외장색) 필드 추가. 차량 버튼 글자는 "더 뉴 그랜저 · 색 이름". 색 고르기 팝업은 아직 (지금은 예전 차종 목록 `showVehiclePicker` 가 뜬다 -> 3단계에서 색 목록으로 교체)
- 2026-11-10 2단계 완료:
  - `model3d/Mesh.kt`(`MeshBuilder.grid/quad/tri`, `Part`, `Model3D`, `Material`, `Kind`), `model3d/GrandeurModel.kt`(`GrandeurModel.model`, `Paint`)
  - 파트 이름 규칙: `body`, `body:top`, `trim`, `pillar`, `chrome`, `under`, `grille`, `plate`, `lamp:drl|head|rear`,
    `glass:WINDSHIELD|LEFT_ROW1|LEFT_ROW2|LEFT_QUARTER|RIGHT_...|REAR_GLASS`, `roof:{RoofZone.name}`,
    `wheel:FL|FR|RL|RR:tire|dark|rim`(축 중심은 `model.wheels`), `in:*`(실내), `seat:{Seat.name}`, `screen`(17인치, UV 있음), `cluster`(9.9인치),
    `curtain:{Curtain.name}`, `visor:DRIVER|PASSENGER:FRONT|SIDE` (커튼·바이저는 필요할 때만 그린다)
  - 꼭짓점: 위치3 법선3 UV2, 인덱스 없는 삼각형. 법선은 바깥쪽. 뒷면은 `material.inside` 색(도어 트림/천장)
  - 테스트 `model3d/GrandeurModelTest.kt` 가 소프트웨어 렌더로 `app/build/model-preview/sheet.png` 를 만든다. 공식 360 프레임과 눈으로 대조함
