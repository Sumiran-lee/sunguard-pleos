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
- [x] 3. GLES 렌더러(TextureView 기반) + 메인 차 안 햇빛 카드, 주행 화면 차, 탑뷰에 연결
- [x] 4. 테슬라급 UI 다듬기(메인, 주행 화면, 시각 모드) — 웹 미리보기로 확인 후 앱에 반영. 실기기 확인은 7단계
- [x] 5. 햇빛 안내 강화: 루프 구역·커튼·선바이저 권고, 광선 시각화, 단위 테스트
- [x] 6. 차량 시각 모드: 버튼, 외부 추적 카메라 + 운전석 시점, 17인치 화면에 앱 실화면 텍스처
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

## 2026-11-11 사용자 추가 지시 (Fable 이어서)

- "실제 텍스쳐가 각진 느낌 없이, 광택이 나고, 실내도 아름답게 실제 텍스쳐. 진짜 리얼월드 차처럼."
- "기본 색은 실버 외관, 화이트 톤. 실제 그랜저 색상 라인업 반영."
- 에뮬레이터는 성능을 많이 먹으니 지금은 쓰지 말 것. 컴퓨팅 적게 쓰는 범위에서 할 수 있는 건 다.
  (Android Studio 가 띄운 Medium_Phone 에뮬레이터가 켜져 있었지만 건드리지 않았다.)

### 한 일 (빌드 성공, 단위 테스트 82개 실패 0)

- 색상 라인업 `model3d/Finish.kt`: 외장 10색 + 캘리그래피 블랙 잉크 2종(`Paint`, `Coat` METALLIC/PEARL/MATTE),
  내장은 공식 가격표 6종(`Interior`): 블랙/라이트 그레이 투톤(기본, "화이트 톤"), 브라운/라이트 그레이 투톤,
  인디고/브라운 투톤, 버건디 원톤, 브라운 원톤, 블랙 모노톤. 블랙 잉크는 블랙 모노톤만(`Interior.resolve`).
  Codex 가 넣었던 가짜 "라이트 화이트 · 시각화"는 없앴다(예전 저장값은 기본값으로 읽음).
  출처: cardong.co.kr 더 뉴 그랜저 가격표(외장 10, 내장 6). 색 값은 사진 기반 근사.
- 메시(`GrandeurModel.kt`): 차체 단면 18→28점(둥근 아래 모서리·어깨), 스테이션 0.04 m, 앞 평면 라운딩 0.75 m,
  검은 클래딩은 문 아래 띠만, 옆창 위 크롬 DLO + 블랙 루프, 20인치 터빈 휠(72분할, 브레이크 디스크, 얇은 사이드월),
  보닛·트렁크 H 엠블럼, 그릴 격자 새틴, 좌석 조형(볼스터·허리·머리받침), 도어 트림(아래/앰비언트/은색 선/위),
  대시(윗면·은색 선·앰비언트·가니시·아랫면, 양끝 감쌈), 17인치 화면 0.360×0.236 m, 공조 패널, 룸미러,
  슈퍼타원 더블 D컷 휠, 콘솔(트레이·가니시·암레스트). rbox 분할은 크기 비례(16~44).
- AO: `model3d/Occlusion.kt` 3 cm 복셀 + 꼭짓점당 14방향. 앞/뒷면 따로(STRIDE 10, AO=8, AO_BACK=9).
  `GrandeurModel.prepareAsync()` 로 백그라운드 선생성(GrandeurView init 에서 호출).
- 셰이더 `model3d/GrandeurShader.kt` (GLSL ES 1.00, glslangValidator 통과):
  선형 조명 + ACES 톤매핑(노출 0.62), 스튜디오/야외 환경 반사, 도장(메탈릭 플롭·플레이크·클리어코트, 매트),
  유리 프레넬, 크롬, 헤어라인 알루미늄, 가죽 결(법선 흔들기)·퀼팅·타공·스티치, 우드 결, 고무, 직물,
  실내 면은 창·루프를 지난 햇빛만 받음(`cabinSun` = CabinSunModel.exitWindow 그대로, 테스트로 8000건 일치 확인),
  스텐실 바닥 그림자(해 방향, 탑뷰는 끔), 도로 장면 하늘 돔.
- 장면 계층: `VehicleScene.style(part)` → `PartStyle`, `SceneLook`(유니폼·재질 수치·바퀴 회전·배경 역톤매핑),
  `CameraRig`/`Mat4`(순수 코틀린 행렬). GL(`ui/GrandeurView.kt`)과 JVM 미리보기가 같은 코드를 쓴다.
- `GrandeurView.backdrop`: 메인 카드 0xFFF2F3F5(둥근 모서리 클리핑), 탑뷰·내비 차 0(투명), 시각 모드 0xFFE9EEF4(하늘).
- 차량 버튼 팝업: "외장 색상" 12 + "내장 색상"(블랙 잉크면 블랙 모노톤만), 투톤 견본 원.

### 이어서 한 일 (같은 날, 빌드 성공·단위 테스트 85개 실패 0)

- 메인 화면 왼쪽 아래 [차량 시각 모드][주행 시작]. `DrivingActivity.EXTRA_VISUAL` 로 열자마자 시각 모드.
- 시각 모드 9.9인치 클러스터: 기어·속도·시각·지금 안내 한 줄(`DrivingActivity.drawCluster`, 0.5초마다). 17인치는 기존 앱 화면 캡처.
- 도로 장면 하늘 돔 + 실제 해 위치의 해 원반(운전석에서 정면 눈부심이 보임). 투명 배경 뷰의 그림자는 2.9 m 밖에서 흐려짐.
- 메인 카드 해 표시 오버레이를 3D 카메라 행렬로 투영(차를 돌려도 해 위치가 맞음).
- 모델 생성(데스크톱 JVM 약 5초: 메시 2.2초 + AO 2.4초) → 캐시 파일(`ModelCache`, 앱 cacheDir, 설치 시각 키)로 두 번째 실행부터 즉시 로드.
- 외장색 RGB를 공식 360 사진 12장과 나란히 비교해 조정(버건디·블루·그레이 어둡게). 휠 어둡게, 사이드미러 재조형.
- 미리보기 결과 사본: `design-previews/grandeur-upgrade/jvm-render/render-*.png` (JVM 셰이더 포트 렌더. 실기기 캡처 아님)

### 아직 못 한 것 / 다음 할 일

- 실기기·에뮬레이터 캡처 검증 전부(사용자가 에뮬레이터 사용 보류). GL 셰이더는 glslang 문법 검사와 JVM 포트로만 확인.
- 첫 실행 모델 생성 시간의 실제 단말 측정. 느리면 AO 방향 수(14)·복셀 크기(3 cm)를 줄이거나 빌드 때 에셋으로 굽기.
- 실내 근접 컷(좌석 퀼팅·타공은 1.6 m 안에서만 보임)과 도어 트림 세부.

### 에뮬레이터 없이 확인하는 법 (중요)

- `GRANDEUR_PREVIEW=1 sh ./gradlew :app:testDebugUnitTest --tests '*GrandeurRenderPreviewTest*'`
  (`GRANDEUR_PREVIEW_ONLY=exterior,cabin,driver,chase,paints,interiors` 로 골라서). 결과 `app/build/model-preview/render-*.png`
- `test/.../model3d/ShaderPort.kt` 는 GLSL 을 줄 단위로 옮긴 것. **셰이더를 고치면 ShaderPort 도 같이 고친다.**
- 셰이더 문법 검사: 단위 테스트가 `app/build/shaders/grandeur.{vert,frag}` 를 남긴다.
  `cp ~/Library/Android/sdk/emulator/lib64/vulkan/glslangValidator <scratch>/glslang && chmod +x` 후 두 파일 검사.
- 공식 사진과 비교: `design-previews/grandeur-ref/vr360/T4A_001.png`(실버 정면 3/4), `WBP_011.png`(정측면).

## 2026-11-11 웹 미리보기로 UI 다듬기 (같은 날 이어서, 빌드 성공·단위 테스트 88개 실패 0)

사용자 지시: "웹 화면에서 같은 UI 를 띄워 웹에서 테스트할 수 있는 부분을 확인하고 앱에 똑같이 적용. 실제 앱 수준으로 다듬어." (에뮬레이터는 계속 보류)

- `tools/web-preview/` (README 참고): 앱 화면을 dp 그대로 HTML 로, 3D 는 앱 셰이더·메시·재질 값을 WebGL 로 그대로 그림.
  데이터는 `WebPreviewExportTest`(GRANDEUR_WEB=1)가 만든다. 헤드리스 Chrome 캡처 `shot.sh`. 캡처 모음 `design-previews/grandeur-upgrade/web/`.
- 웹에서 확인한 것: GLSL 이 실제 GPU(ANGLE)에서 컴파일·렌더됨(JVM 포트와 같은 결과), 깊이 24/스텐실 8, 바닥 그림자 정상.
  데스크톱 GPU 기준 1280×720 한 장면 약 3 ms(꼭짓점 약 35만, 그림자 포함).
- 웹에서 찾아 앱에 고친 것:
  - 태블릿 메인 카드에서 실내 3D 가 정보 판·미니 지도에 가려짐 → `Inset`(3D 위를 덮는 UI 영역) + `CameraRig.viewProjection`(빈 곳에 맞춰 렌즈 이동),
    `MainActivity.updateCabinSafeArea`(왼쪽 정보 판 폭 42%, 위 40dp, 아래 미니 지도 겹침). 해 표시 오버레이도 같은 행렬.
  - 카메라별 화면비 맞춤(`CameraRig.FIT`): 외관 1.75, 실내 1.8, 탑뷰 0.44(주행 화면 좁은 '차 안 햇빛' 카드에서 차 옆이 잘리던 것).
  - 메인 3D 카드: 시점 탭을 오른쪽 위 세그먼트(`SegmentedTabs` fitted=false), 차광 미리보기는 스위치(`SwitchPill`), 평소엔 중복 권고 문구 없음
    (미리보기 중에만 "적용한 것 · 실제 차량 제어 아님"). 좌석 상태는 카드 가장자리 글자 대신 3D 좌석 위 핀(탑뷰는 차체 옆으로 빼서 선으로 연결).
  - 주행 화면: [차량 시각 모드] 를 장면 가운데 왼쪽에서 왼쪽 아래 속도 칩 옆으로.
  - 차량 시각 모드(`VehicleModeView`) 새 배치: 왼쪽 위 속도·기어 | 차 이름·시각, 오른쪽 위 닫기, 아래 권고 한 줄(상태 색 점) + 시점 탭(검은 선택) + 스위치 + 일시정지.
  - 내비 위 작은 차는 실내(in:*, 화면) 를 안 그림(좌석 윤곽은 남김) — 꼭짓점 약 1/4 절약.
  - 차량 버튼에 외장색 견본 원, 연결 상태 글자 11sp → 13sp(가이드 최소 12sp).
- 모델이 준비되기 전 UI 스레드가 모델을 읽지 않게 `GrandeurModel.isReady`.

### 남은 것

- 실기기·에뮬레이터 캡처 확인(7단계). 웹은 데스크톱 GPU 라 차량 GPU 정밀도·성능은 모름.
- 웹 주행 화면의 3D 도로·지도는 단순 그림(실제 `DriveSceneView`·지도 타일 아님). 배치 확인용.

## 2026-11-11 외관 모델 새로 만들기 (진행 중)

사용자 지시: "구매는 절대 안 한다. 네가 전부 구현해서 새 모델을 만든다. 시중 퀄리티가 되게 하나하나 다 깎아. 프로급 테크닉, 아주 깊게 생각해."

### 방식 (코드: `model3d/Surfacing.kt`, `GrandeurBody.kt`, `GrandeurExterior.kt`)

- `Surfacing.kt` 모델링 커널: 암시적 솔리드(`Field`) + 곡률 연속 필렛(`Blend.fillet`), 뼈대 광선으로 겉면 격자(`Shell`, 꺾임·길이 적응 분할, 법선은 기울기),
  스칼라 함수로 자르기(`Patch.split/carve`, 얇은 띠는 조건을 하나씩), 가장자리 벽·모서리 법선(`Cut.wall/bevel`), `Convex`/`Path2`(2D 영역·선), `Skin`(조각 모음, `paint/inset/groove`).
- `GrandeurBody.kt` 형상: 차체 = 벽(옆 `WIDTH`, 앞 `frontN`, 뒤 `rearN`) + 3차 초타원 돔(`DOME_H`, `DOME_LIFT`, 중심선 `TOP_C`), 온실 = 옆 유리면 `glassY` + 윗면 `roofZ`.
  둘의 합집합(`whole`, 뒤쪽은 용접 필렛)을 차체 격자·온실 격자가 나눠 덮는다(`patches()`).
- `GrandeurExterior.kt` 마감: 옆 창·B필러·오페라 글라스·크롬 DLO, 가운데 검은 띠(앞유리·루프 6구역·뒷유리), 카울, 그릴 개구, 로커, 주간주행등, 후미등, 뒤 범퍼 띠·밸런스,
  번호판, 가니시, 핸들, 패널 틈(도어 3, 펜더, 쿼터, 주유구(왼쪽만), 보닛, 트렁크).
- 예전 `GrandeurModel.body/greenhouse/faces` 는 더 이상 안 부른다(실내·바퀴·미러는 아직 예전 코드, 새 차체에 맞춰 고쳐야 함).

### 사진 보정 (중요, 다시 구하지 말 것)

- 참고: 공식 360° 실버(T4A) 60장을 스크래치패드 `ref/T4A/001..060.png` 에 받아 씀(저장소엔 일부만: `design-previews/grandeur-ref/vr360`). URL 패턴은 위 "참고 자료".
- 카메라: 프레임 56 정면, 6°씩(11 왼쪽 옆, 26 뒤, 41 오른쪽 옆). 거리 **20.5 m**(60장의 실루엣 선이 한 볼록 윤곽에 0.5 px 로 접하는 값, `consist.py`),
  내려본 각 0.0286 rad, 중심 높이 0.7293 m, 축 거리에서 156.7 px/m(길이 5.035 m = 789.5 px), 주점 (470, 257.5). 차 중심 = 길이 중앙.
- 사진 속 바퀴 간격은 2.83 m(앞축 n=1.008, 뒤축 n=3.837, 축 높이 0.355). 제원(2.895)과 다르지만 사진에 맞췄다.
- 도구(`tools/model-fit/`, 파이썬은 `~/opt/anaconda3/bin/python3 -I`): `cam.py`(투영), `hull.py`(높이별 평면 윤곽 복원), `table.py`, `slice.py`(모델 단면과 비교),
  `fitdome.py`, `go.sh`(내보내기 + 참고 카메라 캡처 `tools/web-preview/ref.html?frame=N`), `cmpref.py`(모델/참고/실루엣 차이), `ext.py`(행별 가장자리 차이 px).
  스크립트 안의 스크래치패드 경로는 세션마다 바뀌니 고쳐 쓴다.
- 현재 일치도: 정면·후면·옆 실루엣 0~3 px, 비스듬한 각 1~6 px(지붕 모서리 5~9 px).

### 남은 일 (순서대로)

1. 휠(20인치 터빈, 사진처럼 20날 투톤) 새로, 휠하우스 안쪽, 아치 띠
2. 그릴 격자·멀티셀 헤드램프·앞 번호판·엠블럼, 사이드미러 새로
3. 셰이더: 스튜디오 환경·도장·유리 틴트·바닥 접지 그림자(웹 미리보기로 확인), `ShaderPort` 정리
4. 펜더 주름선(주간주행등 끝 → 미러), 뒤 펜더 주름, 차 바닥판
5. 실내를 새 차체에 맞추기(도어 트림·대시 위치, 유리 너머 모습), 컷어웨이 확인
6. 테스트 고치기(`GrandeurModelTest` 등), 모델을 빌드 때 구워 에셋으로(첫 실행 생성 시간), 꼭짓점 수 줄이기(LOD)

## Codex 인계 후 체크포인트 (2026-11-10)

- 외장 기본값 AERO_SILVER. 외장 12항목(블랙 잉크 2항목 포함), 공식 참고 내장 4항목과 시각화 전용 라이트 화이트를 선택/저장.
- `GrandeurView`: TextureView/EGL2, GPU 메시, 반사/클리어코트/가죽/우드, 바퀴 거리 회전, 외부/실내/탑/운전석/추적 카메라.
- `GrandeurCabinView`, `GrandeurTopView`: 메인 및 주행 화면에 실제 메시 연결. `VehicleScene`은 UI와 GL 간 불변 스냅샷.
- `VehicleModeView`: 주행 화면의 차량 시각 모드. 경로 계획 속도 재생, 정지, 시점 전환, 차광 권고 미리보기.
- `DrivingActivity`: 주행 루트만 캡처해 실제 17인치 화면 메시의 텍스처로 전송. 오버레이 재귀 캡처 없음.
- 시각 모드 종료 시 원래 거리/시각 복원. 일반 모드에서 속도 끊김은 정지 유지. 회전/Activity 재생성 복원 구현.
- 빌드 및 JVM 테스트 1차 통과: 74개 중 실패 0, 오류 0, 기존 skip 1. 이후 렌더러 수명주기 보강분 재검증 중.
- `GrandeurExperienceTest`: 실 EGL 렌더링, 모드 진입/이동/정지/복귀/재생성, 화면 캡처 자동 검증을 추가. 아직 결과 확인 전.
- 테스트 폰 AVD가 과다 메모리를 사용해 직접 띄운 인스턴스만 종료 후 2GB/2코어/no-snapshot으로 재실행. Pleos 실차/에뮬레이터는 조작하지 않음.
- 중요: 사진 기반 절차적 메시이며 공식 CAD 복제가 아님. 치수/6구역 배치는 이전 기록의 가정 유지. 라이트 화이트는 공식 내장색으로 표시하지 않음.

## 2026-11-11 Codex 마무리 — Fable 형상 보존

- 차체 필드·돔·실루엣 보정·터빈 휠·그릴을 유지했다. 새 차체를 다른 모델로 교체하지 않았다.
- `Patch.split`은 재투영 대신 실제 삼각형 변에서 자른다. 재차 잘린 변이 곡면의 다른 분기로 튀는 문제를 막는다.
  좌우는 독립된 꼭짓점 법선으로 마감한다. 베벨 법선과 표면 오프셋용 원래 법선을 분리해 중복 베벨·홈의 변형을 막는다.
- 후면 데크와 수직 꼬리가 만나는 부채꼴 격자에 빈 면이 있었다. 동일한 `whole` 필드에서 후면 광선으로 그 구간만 재분할했다.
  `rearDeckIsClosedAcrossTheTail`이 좌우 5곳 × 높이 3곳에서 표면의 폐쇄와 원래 필드 위치를 검사한다.
- 실내 도어 트림·격벽·뒤 선반·대시 폭을 새 차체에 맞춰 외관 밖으로 튀어나오지 않게 했다.
- Fable 마지막 GLSL 변경(도장·소프트박스·유리·금속·접지 그림자)을 `ShaderPort.kt`에 반영했다.
  스튜디오는 부드러운 접지 그림자, 도로는 방향성 그림자를 쓴다. 절개 시 숨긴 부품은 그림자도 숨긴다.
- 메인 카드에는 첫 프레임까지 로딩 안내를 표시한다. 렌더 오류 안내는 다른 상태 갱신으로 지워지지 않는다.
- 완성 메시와 AO를 손실 없이 `assets/models/grandeur.mesh`에 담았다. 원본 Float32·재질·바퀴 좌표와 디코딩 결과를 비교한다.
  APK의 `GRANDEUR_MODEL_REVISION`과 에셋 지문이 맞을 때만 로드한다. 에셋이 없거나 오래되면 원래 생성 코드로 복구한다.
  재생성: `sh tools/bake-model.sh`. 옵트인 생성 테스트는 Gradle up-to-date 때문에 생략되지 않게 했다.
- 웹 검증 자동화: `tools/web-preview/review.mjs`, 결과 `design-previews/grandeur-upgrade/final/`.
  앱에서 내보낸 동일 메시·셰이더로 외관·후면·실내·운전석·메인 3시점·주행 8화면 캡처, 카메라 불일치와 WebGL 오류 검사.
- 에뮬레이터·실기기는 사용하지 않았다. 실제 Android GPU 성능, 차량 연결, 터치 동작은 이번 웹 검증 범위 밖이다.
- 최종 수치·빌드 결과는 `design-previews/grandeur-upgrade/final/RESULTS.md` 참고.

- APK 검사에서 AAPT가 `.gz` 에셋을 풀고 확장자를 제거하는 것을 발견했다. 압축 내용은 그대로 두고 파일명을 `grandeur.mesh`로 바꿔 패키징·로더를 일치시켰다.

### 마무리 검증 결과

- 전체 단위 테스트 95개: 통과 85, 실패/오류 0, 조건부 JVM 미리보기 등 skip 10. `final/unit-tests.json`에 요약을 보존했다.
- 패키징 파일명 수정 후 BakeModelTest 재실행·원본/복원 비교 통과. 앱 APK와 AndroidTest APK 최종 빌드 성공.
- 실행 테스트는 에뮬레이터 보류에 따라 미실행.
- 최종 압축 에셋 76파트 / 867,819꼭짓점 / 5,549,170바이트. `verify-model-apk.py`로 APK에 포함된 파일명·바이트·소스 지문까지 대조했다.
- 최종 웹 캡처 8개 모두 카메라 불일치 없음, WebGL 오류 0. `final/web-validation.json`에 기록.
- 원본 Fable 작업은 Git 이력 및 기존 파일에 보존했다. 이번 변경은 커밋/푸시하지 않았다.

## 2026-11-11 실내·터널 햇빛 10초 예고·시점 조작

- 사용자 추가 지시: 햇빛 위치에 따른 그림자, 스마트 비전 루프/블라인드/앰비언트가 있는 실내, 터널 밖 햇빛 10초 전 해당 방향 앰비언트 반응. 이어서 운전석과 실내 시점 조작도 요청했다.
- `CameraMotion`/`CameraGestures`: 좌우·상하 드래그, 핀치 확대/축소. 운전석/LOUNGE는 눈 위치 고정. 시각 모드 초기화 버튼과 상태 복원, 메인 실내 카드 조작도 연결했다.
- `CabinControlsView`: 루프 6구역, 블라인드 3개, 앰비언트 색상 수동 미리보기. 설정은 짧은 화면에서 스크롤한다.
- `TunnelLightPredictor`: 현재 속도 기준 미래 위치·시각·방위의 실제 햇빛/착석자 노출을 0.25초 간격으로 찾고 경계를 세분화한다. 야간/정차/속도 미수신/겹친 터널/출구 뒤 그늘을 처리한다.
- `AmbientCue` → `VehicleScene` → `SceneLook` → GL/JVM 렌더러: 방향별 부드러운 앰버 예고, 문구/클러스터 카운트다운, 터널 어두움과 간접조명. 임의 실차 앰비언트 속성 ID는 넣지 않았다.
- `GrandeurCabinDetails`: 기존 표면을 따른 루프 프레임·블라인드 카세트·상단바·조명. 커튼도 새 차체 표면에 맞췄다. 그림자는 낮은 태양도 실제 고도(수치 하한 0.2도)를 따른다.
- 실내에서 올려다볼 때 투명 유리가 중복 합성되는 문제를 확인했다. `glassShell`의 평면 뼈대를 볼록하게 유지하고 높이를 조정했다. 차체/유리 필드 곡면은 바꾸지 않았다. 15지점에서 유리면이 한 겹인지 검사한다.
- 최종 단위 테스트 106개: 96 통과, 실패/오류 0, 조건부 미리보기 10 생략. GLSL 검사, 앱 및 AndroidTest APK 빌드 성공. 모델 84파트, 압축 5,372,497바이트. APK 내부 바이트/소스 지문 대조 통과.
- WebGL 19화면 캡처 및 브라우저 터치 드래그/핀치/초기화·루프·블라인드 조작 검사 통과. `design-previews/grandeur-upgrade/cabin-lighting/RESULTS.md` 및 JSON/PNG 참고.
- 에뮬레이터/실기기 실행은 보류를 유지했다. 실제 앰비언트 하드웨어 출력은 미연결이다. 커밋/푸시하지 않았다.

## 2026-11-11 UI 다듬기 (Opus, 테슬라식)

사용자 지시: "UI 를 완벽하게 깎고, 모든 구도에서 실제 사용자가 아름답게 느끼도록(테슬라 UX처럼)." 시안 없이 바로 구현함(사용자 지시).
상세와 캡처: `design-previews/grandeur-upgrade/ui-polish/RESULTS.md`.
- 시각 모드: 아래 독 하나(탭 | 차광 | 설정·일시정지 아이콘), 위 오른쪽 아이콘 버튼(초기화는 시점을 바꿨을 때만), 실내 설정 시트(지붕 도식·블라인드 칩·앰비언트 색 점)
- 새 부품 `ui/IconButton.kt`, `SegmentedTabs.pill`, `SwitchPill(flat=true)`. 웹 `app.html`/`app.css` 같은 배치(`.glass .dock .iconbtn .roofmap .bchip .dots`)
- 구도: 외관 카메라 당김, 해 궤도 원 옅게, 컷어웨이 카메라 조정, 운전석 시선 올림(Kotlin `CameraRig` 와 `grandeur.js` 같이 고침)
- 실내: 트렁크 바닥·옆벽 `in:trunk`, 뒤 선반 밝게, 직물 노이즈 약하게, 실내 AO 대비 완화(셰이더와 `ShaderPort` 같이)
- 기기 테스트 `GrandeurExperienceTest`: 아이콘 버튼은 설명으로 누름("시각 모드 닫기"), 탭 "실내 전체" -> "전체"
- 웹 캡처용 node: `/usr/local/Cellar/node@22/22.23.2_1/bin/node tools/web-preview/review.mjs` (PATH 에 node 없음)
- 추가 요청(같은 날): 루프 자동 `VehicleScene.autoRoof`(기본 true) + 시트 '자동' 스위치, 알림을 위 가운데로, 앰비언트 대비 강화(터널 기본 0.06, 예고 +0.94, 발광 0.8+1.6x)

## 2026-11-12 피드백 4건 (터치 방향·지도 차·루프 6줄·렌즈)

상세·캡처: `design-previews/grandeur-upgrade/lens/RESULTS.md`. 시안 없이 바로 구현(사용자 지시).
- 실내 드래그는 잡아 끌기(화각/화면 높이 비례). `CameraMotion.drag(..., viewHeightDp)` 와 `grandeur.js` 같은 식
- `RoofZone` 은 앞→뒤 가로 띠 6줄(ROW_1..6). 셰이더 `uRoofA`(1~3줄)/`uRoofB`(4~6줄). 실차 설정 화면을 따른 시트
- `PostFx`(GLSL, 웹 data/post.json 로 내보냄) + `ui/PostPipeline`(ES3 MSAA FBO blit). `GrandeurView.lens`, 주행 차 그림은 끔
- `CarSprite` + `GrandeurView.snapshot`: 지도 위 내 차를 그랜저 모델로

## 2026-11-12 주차 모드 (빌드 성공 · 단위 테스트 130개 실패 0 · 실기기 미확인)

사용자 지시: 야외 주차장 3곳에서 햇빛 방향에 따라 햇빛이 덜 드는 빈자리를 추천하고, 그 자리로 자동 주차하는 것을 테스트. 차 안에서 실제로 쓰는 것처럼.

- 진입: 메인 왼쪽 아래 [주차 모드] (버튼 줄을 [주차 모드][차량 시각 모드] / [주행 시작] 두 줄로).
- 로직(`parking/`, 순수 Kotlin, 테스트 `ParkingTest`):
  - `ParkingLot`: 대형마트(남쪽 매장 12 m) · 강변 공원(느티나무 화단) · 도심 빌딩(서 42 m / 동 24 m). 2.6×5.2 m 칸, 7 m 통로, 한 방향 순환.
  - `ParkingAdvisor`: 머무는 동안 10분마다 해 위치(SolarCalculator) → 차 위 9점에서 해 쪽 광선(건물 각기둥·나무 구형 수관 85%·옆 차 상자). 직달 일사 × 유리 면(앞유리 가중)으로 열기 점수. 전면/후진 중 앞유리가 해를 등지는 쪽. 같은 그늘이면 입구에 가까운 칸. 밤이면 가까운 칸. 전기차·장애인 칸 제외.
  - `AutoPark`: 뒷축 기준 원호(반지름 4.6 m, 그랜저 최소 회전 반경 약 5.9 m에서 계산) + 코너 원호. 후진: 칸 지나 통로 반대쪽으로 붙어 정지 → R → 90° 후진 원호 → 곧게. 전면: 반대쪽으로 붙었다 90° 전진 원호. 여러 기동을 시도해 다른 차와 5 cm 여유·차로 안쪽인 것만 쓴다(못 들어가는 방식은 추천하지 않음).
  - `Shadows`: 바닥 그림자 모양(건물 각기둥 껍질, 나무 타원, 차 2단 상자). 앱과 웹이 같은 식.
- 화면: `ParkingActivity` + `ParkingLotView`(항공 지도). 차는 우리 그랜저 모델을 위에서 도장별로 그린 그림(`ParkSprites`, 비전 루프 불투명, 바닥 그림자 없음 → `VehicleScene.groundShadow`).
  그림자는 해 위치로 투영해 흐린 마스크(8 px/m)로 굽는다. 자동 주차 중에는 차 앞이 위인 추적 카메라, 예상 궤적선(D 파랑 / R 주황, 1 m 눈금), 목표 윤곽, 주차 센서(노랑·주황·빨강), 기어 P R N D, 속도·남은 거리·운전대, 단계 목록. 완료 후 내리기 전 할 일(비전 루프·도어 커튼·후면 커튼·앞유리 가리개).
- 웹 미리보기: `tools/web-preview/parking.html?lot=mart|park|downtown&state=overview|parking|done&t=초`. 데이터는 `ParkingWebExportTest`(GRANDEUR_WEB=1). 캡처 `design-previews/parking/`.
- 남은 것: 실기기 확인(터치·성능·BlurMaskFilter 하드웨어 지원), 실제 차량 연동(현재는 화면 시뮬레이션).

### 2026-11-12 이어서: 실사 질감·나무·탑승자 실루엣 (단위 테스트 131개 실패 0)

- 질감·나무 그림: `ParkingArtBakeTest`(PARKING_ART=1)가 이음매 없는 반복 질감(아스팔트·도로·잔디·보도블록·광장·물·평지붕·유리 옥상)과
  위에서 본 나무 3종(느티나무 단풍·은행나무·소나무, 높이맵 음영)을 `assets/parking/` 에 만든다. 앱(`ParkingArt`)과 웹이 같은 파일.
- 지도: 질감 채우기, 연석, 바퀴 자국, 칸 기름 자국, 닳은 도색, 접지 그늘(AO: 차 바닥·건물 밑동·나무 밑동), 옥상 설비와 그 그림자.
  나무는 그림 위쪽(빛)을 해 방위로 돌려 그리고, 그림자는 나무 실루엣을 해 반대쪽으로 1/sin(고도) 늘여 그린다(잎 사이 틈까지).
- 탑승자: `GrandeurModel.occupant` 앉은 사람 모양(머리·몸통·팔·다리, 운전자 손은 운전대 9·3시). 흰 무광 + 흰색 강조(테슬라식).
  탑승한 좌석만 보이고(VehicleScene.visible), AO 가림에서 빠지며, 작은 내비 차에서는 숨긴다. 꼭짓점 약 +5만.
- 웹 확인: `design.html`(주차장 3곳·실내 바로가기, 나무 해 방위·고도 슬라이더, 질감 실제 축척), `parking.html?tools=1`(주차장·상태 전환, 자동 주차 재생·시간 막대).

## 2026-11-12 기기 영상 피드백: 질감 2차 · 운전자 머리 · 실내 거울 · 앞유리 시점 (단위 테스트 134개 실패 0 · 실기기 미확인)
- 질감(기기 영상 기준): 아스팔트의 4 m 반복 얼룩을 줄이고 37 m 짜리 `macro.png` 얼룩을 아스팔트·도로·잔디 위에 덧칠(게임식 매크로 변화). 잔디는 채도를 낮춘 11월 올리브색, 평지붕은 회색 방수 시트 이음.
- 나무: 높이맵 대신 "잎 송이" 방식(큰 가지 덩어리 합집합 윤곽 + 작은 잎 3~5장짜리 송이 수천 개를 높이 순으로). 종마다 3가지 그림(`tree_*_2/_3`), `ParkingArt.treeAsset` / parking.js `treeAsset` 이 위치로 고른다.
- 운전석 시점: 탑승자 머리·목을 `occupant:<좌석>:head` 파트로 분리, DRIVER 카메라에서만 운전자 머리를 숨긴다(눈이 머리 안).
- 실내(LOUNGE) = 실내 거울: 룸미러 뒤에서 뒤를 보고 좌우 반전(`Rig.mirror`, 투영 x 반전, 컬링 꺼져 있음). 확대 1 → 1.9 에서 앞좌석 → 뒷좌석(앞좌석 사이)으로 이동(`CameraRig.mirrorDolly`), 1 미만은 화각만 넓힘. 끄는 방향도 반전.
- 앞유리(WINDSHIELD) 새 시점: 보닛 위 3.5 m 에서 앞유리 너머 실내. 유리 alpha 0.08. 끌기 ±55°, 위아래 -13~23°, 두 손가락 확대(화각).
- 시각 모드 탭: 외부 · 운전석 · 실내 · 앞유리 · 전체. 웹 app.html 탭도 눌러서 바꿀 수 있다.
- 모델 다시 구움(95 파트). 캡처: `design-previews/views/`, `design-previews/parking/art/`. 확인 페이지: design.html.

## 2026-11-13 촬영용 탭 · 디 올 뉴 싼타페 (단위 테스트 137개 실패 0 · 실기기 미확인)
- 촬영용(`FilmingActivity`, 메인 버튼 줄 [주차 모드][차량 시각 모드][촬영용]): 실제 싼타페에서 화면 공유로 찍을 세 장면을 대본대로 재생. 3D 는 `VehicleModeView` 그대로(시점 탭·끌기·확대), 재생 중 시스템 막대 숨김.
  1. 터널 출구: 60 km/h, 출구 450 m. 터널 안 앰비언트 자동(푸른 보라 0x6C7BFF → AmbientCue 로 해 쪽 주황), 출구 10초 전 위쪽 알림 카드(해 아이콘 · "N초 뒤 정면 햇빛 / 운전석 선바이저를 내리세요" · 남은 시간 고리). 선바이저는 화면에서 내리지 않음. 37초 뒤 멈추고 재생을 누르면 처음부터.
  2. 도심 주행: 45 km/h 끝없이. `CityScene`(264 m 주기 건물 줄, 창 격자 셰이더 CITY=24, 평면 투영 그림자 = 차 그림자와 같은 스텐실 패스, 그림자 짙기 0.52). 차가 그림자 속이면 `carLight`(5점 광선)로 차만 어두워짐(uCarLit). 위 알림에 "N초 뒤 햇빛/건물 그늘". 아침(12°, 오른쪽 앞) · 낮(55°, 왼쪽 앞) · 석양(5°, 왼쪽 뒤). 해가 낮을수록 햇빛·하늘이 붉다(`SceneLook.sunTint`, uSunTint).
  3. 자동 주차: `ParkingActivity` 를 싼타페 도장·강변 공원으로 열고(EXTRA_LOT, EXTRA_AUTOPLAY) 2.2초 뒤 1순위 자리 자동 주차. 주차 지도 차 그림도 싼타페 모델(ParkSprites 가 차종별 GL 문맥).
- 싼타페 3D(`SantaFeBody`/`SantaFeExterior`/`SantaFeModel`, `Vehicle` enum): 그랜저와 같은 암시적 솔리드 방식. 제원 4830×1900×1720, 축거는 그랜저 바퀴 자리와 같게(2.829). 참고 사진: 위키미디어 공용 "Hyundai Santa Fe 2.5T Calligraphy MX5 Creamy White Pearl (1–24)", Damian B Oh, CC BY-SA 4.0 (`tools/web-preview/ref/santafe/`). H DRL·검은 그릴 띠·범퍼 ㄷ자·각진 아치 클래딩·검은 필러 창 띠·H 후미등·루프랙. 바퀴는 그랜저 휠을 21인치로 키워 옮김(MeshBuilder.warp), 실내는 그랜저 실내를 0.18 m 올려 씀(카메라도 `Vehicle.cabinLift`, 셰이더 uCabinLift 로 실내 햇빛 상자도 같이). 색: `Paint.SANTA_FE_CREAMY_WHITE`, `Interior.SANTA_FE_GRAY`(그랜저 목록에서는 빠짐: `Paint.GRANDEUR`, `Interior.allowed`).
- 모델 굽기: `BakeModelTest` 가 grandeur.mesh + santafe.mesh 둘 다, `verify-model-apk.py` 도 둘 다 확인. 앱은 `GrandeurView.useSantaFe(context)` 로 구운 파일을 읽는다.
- 웹: `santafe.html`(3D 보기, 실차 사진 비교 4쌍, 촬영 장면, 시간대 3, 시점 4, 사진 24장과 출처). 데이터 `data/santafe/`, `grandeur.js` 는 `?vehicle=santafe` 또는 `load('', 'santafe')`. 도심 장면도 웹으로 그린다. design.html 맨 위에 링크.
- 남은 것: 실기기에서 두 모델 동시 메모리, 도심 장면 프레임 속도, 알림 카드 위치 확인. 싼타페 실내는 색만 싼타페(대시 형상은 그랜저).

## 2026-11-13 싼타페 모델 보강 · 메인 차 고르기 (단위 테스트 137개 실패 0 · 실기기 미확인)
- 외관(실차 사진 비교로 고침): 앞 위 검은 띠를 0.855–1.000 으로 키우고 마름모 격자 그릴(실제 살 geometry), 헤드램프 속 가로 LED 두 줄·프로젝터 셋, H 주간주행등(위 가로선 + 바깥 세로), 범퍼 가운데 검은 막대·모서리 검은 [ 자·큰 아래 격자 그릴. 옆은 1.065 m 어깨 주름(반사선), 아치 클래딩 12 cm·2.4 cm 돌출, 벨트 몰딩(검은 띠), 뒷문 선 정리. 휠은 절삭면 밝은 금속·홈 짙게. 유리는 더 짙게(alpha 0.975).
- 메시 결함 수정: 벨트·뒤 얼굴에서 둘레 훑기 격자가 접혀 유리 삼각형이 겹치던 것(톱니처럼 밝게)을 옆/뒤로 쏜 광선 격자(`SantaFeBody.sideCap`/`rearCap`)로 바꿈. 몸통·온실 법선은 각자 면에서(`Shell.normalField`). 온실 뒤 끝이 테일게이트 밖으로 1.4 cm 나와 z-fighting 하던 것, 그랜저 트렁크 벽이 테일게이트를 뚫던 것(실내 뒤쪽 x 압축) 수정. 실내 올림 0.18 → 0.15(도어 트림이 유리를 뚫지 않게).
- 광택: 셰이더 도장 클리어코트 비중을 바탕 밝기만큼 올림(흰색에서도 반사·지평선이 보인다). 그랜저 은색·짙은 색은 그대로.
- 메인: 차 버튼 팝업 맨 위 [그랜저 | 싼타페]. 차종은 외장색이 정한다(`Paint.vehicle`, `VehicleScene.vehicle` 은 계산값). 싼타페 외장 8색(크리미 화이트 펄/매트, 어비스 블랙, 에코트로닉 그레이, 페블 블루, 사이버 세이지, 오카도 그린, 얼씨 브래스 매트 — 근사값), 내장 그레이 투톤·피칸 브라운 투톤·블랙. 메인 3D·차량 시각 모드·주차 모드·지도 차 그림이 모두 따라간다(GrandeurView 는 장면 차종이 바뀌면 GL 문맥에서 모델을 갈아 끼운다).
- "추가 차광 권고 없음": 띄우지 않는다(차량 시각 모드 위 알림 판, 메인 카드 차광 미리보기 줄, 웹 app.html).
- 웹: santafe.html 에 외장 색상 8 렌더 추가, 모든 캡처 새로. 사본 `design-previews/santafe/`.

## 2026-11-14 싼타페 실차 대조 2차 · 촬영 준비 (단위 테스트 137개 실패 0 · 실기기 미확인: 연결된 기기 없음)
- 실차 사진(sf01·11·13·20) 치수 대조로 고침: 앞 얼굴(검은 띠 0.800–0.965, 그 위 보닛 턱, 넓은 검은 가로 막대 0.545–0.675, 아래 그릴 0.265–0.445, 범퍼 바닥을 0.24 로 내림), 뒤(낮은 H 후미등 0.645–0.780 = 짙은 붉은 렌즈 `lamp:tail` + 켜진 H, 가운데 검은 띠, 흰 범퍼 띠, 검은 아랫단 속 반사판·번호판·새틴 스키드, 더 선 넓은 뒷유리, 스포일러 `spoiler`, 크롬 SANTA FE 글자, 엠블럼 1.07), 옆(문 아래 클래딩을 0.505 까지 + 새틴 띠), 휠(`GrandeurWheels.build(straight = true)`: 곧은 살 V 12쌍).
- 메시 결함: 뒤 모서리 찢김의 원인은 벨트 아래 온실 덩어리가 둥근 차체 모서리 밖으로 2 cm 나온 것(`SantaFeBody.greenhouse` 에서 차체 안으로 가둠). 뒤 모서리·벨트 턱·뒷유리는 각각 `cornerCap`/`ledgeCap`/`backCap` 광선 격자로. A필러 계단 구멍은 `sideCap` 이 경계 밖 칸을 빠뜨리던 것(가상 점으로 이어 정확히 자름).
- 앰비언트: "…앰비언트 예고" 같은 글 알림을 모두 뺌(VehicleModeView, DrivingActivity, 촬영 터널 대본, `AmbientCue.label` 삭제). 촬영 터널 대본은 0~1.5초 앰비언트 라이트 꺼짐 → 켜짐(잠깐 더 밝게) → 출구 10초 전 해 쪽 주황 → 밖에서 2초에 걸쳐 평소 밝기. `VehicleScene.ambientPower`(null 아니면 띠 밝기만 크게, 실내로 번지는 빛은 0.10 배: 실내 전체가 물들지 않게), 꺼져 있으면 띠도 빛나지 않음.
- 촬영용·주차 화면 `FLAG_KEEP_SCREEN_ON`.
- 웹: 싼타페 장면 `tunnel-off`/`tunnel-on` 추가, santafe.html 에 앰비언트 꺼짐→켜짐 줄, 캡처 전부 새로(`design-previews/santafe/` 24장). 싼타페 모델 102 파트 7,576,611 바이트.
- 남은 것: 실기기 설치·재생 확인(프레임 속도, 알림 카드 위치), 싼타페 대시보드 형상(아직 그랜저), 아치 클래딩 가장자리 잔흠, 머플러.
- (이어서) 차광 미리보기: 기본 켬, 스위치는 독에서 빼 실내 설정 시트 맨 위로(촬영용 재생은 끈 채 시작). 싼타페 실내: `GrandeurModel.buildInterior(b, santaFe = true)` → `santaFeDash`(파노라믹 커브드 디스플레이 한 장에 계기판+내비, 수평 대시 층(밝은 패드·송풍구 띠·앰비언트 선), 공조 패널·다이얼, 조수석 선반, 넓은 콘솔·듀얼 충전 트레이·컵홀더, 둥근 운전대·점 넷·칼럼 변속 레버). 좌석·문 안쪽은 그랜저 것 그대로.
- (이어서) 싼타페 실내 화면: 실차 규격(12.3인치 계기판 + 12.3인치 내비, 각 292 × 110 mm = 8:3)으로 화면 판을 다시 잡고 네 꼭짓점을 둥글게(검은 조각), 디스플레이 틀도 둥근 모서리. 계기판이 림에 가리지 않게 화면을 3.5 cm 올리고 싼타페 운전대는 1.5 cm 낮춤. 그림은 `ui/DashArt`(8:3): `wideCluster`(속도 원 · 기어 원 · 시계 · 안내), `fitWide`(주행 화면 캡처를 늘이지 않고 잘라 채움), `navScreen`(촬영용). 촬영용 장면은 차 안 화면이 비어 있었다(주행 화면이 없어 아무도 그림을 올리지 않음) → `FilmingActivity.screens` 가 0.5초마다 올린다. 웹 app.html 도 싼타페면 같은 식.
- (이어서) 실내 설정 시트 단순화: 차광 미리보기 스위치 줄 / 스마트 비전 루프 자동 스위치 + 루프 그림 + 모두 투명·모두 불투명 / 전동 커튼 칩 셋. 설명 글·줄 수 표시·앰비언트 색 고르기 삭제. 앰비언트는 햇빛색 고정(`AMBIENT_SUN` 0xFFB454, `VehicleScene.ambient` 기본값). 위 알림의 "실제 차량 제어 아님"·"수동 미리보기" 문구 삭제. 웹 app.html 시트도 같은 배치.
- (이어서) 시각 모드 겹침 UI 를 반투명 유리로: 속도 판·알림·독(`VehicleModeView.GLASS` 0xBFFFFFFF + 밝은 테 1dp, 그림자 없음), 둥근 버튼(`IconButton` glass), 설정 시트(0xCCFFFFFF, 칩은 옅은 먹색 반투명), 촬영 알림 카드. 웹 app.css `.glass` 도 같은 값(웹은 뒤 흐림이 있고 앱은 없다). 실기기 미확인.
- (이어서) 현대 엠블럼: `HyundaiEmblem`(그랜저·싼타페 공용) — 가로 1.94:1 타원 고리, 오른쪽으로 기운 두 세로 획(위아래가 고리 안쪽 곡선에 잘려 고리와 한 덩어리), 오른쪽이 올라가며 S 로 휜 가로 획. 그랜저 모델도 다시 구움(파트 수 그대로, 바이트 수 바뀜).
- (이어서) 엠블럼을 원본 로고 그림에 맞춰 다시(`HyundaiEmblem`: 얇은 위아래·두꺼운 옆 고리, 왼쪽 획은 아래가·오른쪽 획은 위가 두껍고, 가로 획 윗변은 오른쪽으로 솟고 아랫변은 왼쪽으로 내려가 물방울 두 개가 남는다). 전동 커튼: 위 끝선을 둥글게(`blindTop` softmin), 뒷유리 커튼은 둥근 사다리꼴, 촘촘한 망사 + 올라오는 끝의 가로 막대는 셰이더(`uReveal`), 렌더러가 올라온 정도를 약 0.9초 감속으로 따라가며(`Renderer.raise`, 내려가는 동안에도 그림) 실내 햇빛 가림도 같이 변한다. 주행(추적) 시점은 위아래 -14°~+60°(바닥 가까이부터 위에서). 새 시점 `Camera.REAR_SEAT`("뒷자리": 뒷좌석 가운데에서 앞유리, 가운데 탑승자는 숨김). 탭: 외부·운전석·뒷자리·실내·앞유리·전체. 웹 grandeur.js/app.html 도 같은 식, 장면 `rear-seat`.

## 2026-11-14 안드로이드 오토 (빌드·단위 테스트만 · 실기기 미확인)
- 휴대폰을 안드로이드 오토로 연결하면 `auto/SunGuardCarService` → `auto/CarVehicleScreen`(차 전용 UI). 앱을 직접 열면 기존 UI 그대로.
- 차 화면 두 모드: (1) 앱 화면(기본) — `auto/AppDisplay`가 오토 Surface 위에 가상 화면을 만들고 메인 화면을 그 화면에 띄운다. 메인·주행·주차·촬영·차량 시각 뷰 등 앱 기능 전부가 그대로 돈다. 차 화면 터치(누르기·끌기·두 손가락)는 맨 위 액티비티(또는 팝업)로 넘긴다. 오토 버튼 줄은 안정 영역(onStableAreaChanged)만큼 앱 내용을 안쪽으로 밀어 가리지 않는다. 위 버튼: 처음 화면 · 뒤로 · 3D 화면. (2) 3D 화면 — 차 전용 3D(시점·차종·커튼·해 방향), 지도 버튼의 격자 아이콘으로 앱 화면 복귀.
- 앱 화면을 4초 안에 띄우지 못하면(휴대폰 백그라운드 실행 제한 등) 3D 화면으로 바뀌고 카드에 까닭을 보인다. 그때는 휴대폰 설정 > 앱 > 선가드 > '다른 앱 위에 표시' 허용 후 격자 버튼.
- 웹 미리보기: `tools/web-preview/auto.html?mode=app&app=main|drive|visual` (오토 배치 재현, 실제 캡처 아님).
- 내비게이션 템플릿(`androidx.car.app:app:1.7.0`) 지도 자리에 `GrandeurView` 렌더러를 그린다: `attachSurface/detachSurface`(화면에 붙이지 않은 뷰를 렌더러로만 사용).
- 조작: 오른쪽 버튼 4개(시점 6종 순환 · 그랜저/싼타페 · 커튼 올리기/내리기 · 해 방향 5종), 지도 버튼(이동 모드 · 확대 · 축소 · 시점 초기화), 끌기·두 손가락 확대. 도로 장면은 시속 60 km 로 달린다. 차광 미리보기 항상 켬.
- 휴대폰 준비: APK 설치 → 안드로이드 오토 설정에서 버전 번호 10번 눌러 개발자 모드 → 오른쪽 위 메뉴 '개발자 설정' → '알 수 없는 출처' 켜기 → 차(또는 헤드유닛)에 연결 → 앱 목록에서 선가드.
- 정식 플레이스토어 배포는 내비게이션 분류 심사가 필요하다(지금은 시연용, 호스트 검증 ALLOW_ALL).
- 참고: `RouteCatalogTest.eastboundOlympicIsTheWestboundRoadReversed`는 이 작업 전 integrate-all HEAD 에서도 실패(경로 데이터).
