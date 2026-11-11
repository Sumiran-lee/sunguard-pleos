# SunGuard / 더 뉴 그랜저 인수인계

기준: 2026-11-11, Fable → Codex → Fable(실사 렌더링·실제 색상 라인업) 순서로 이어서 구현. 이전 차량 연결 이력은 `docs/HANDOFF-2026-11-07.md`, 단계별 기록은 `PROGRESS.md`.

## 0. 사용자 지시와 작업 규칙

- 한국어로 짧고 정확하게 답변. 이모지/과장 금지. 실제 화면 확인 전 완료라고 하지 않는다.
- 이번 요청은 Fable이 시작한 그래픽 업그레이드를 **계속 구현하고 검증**하라는 지시다. 별도 시안 승인을 다시 받을 필요 없다.
- 차량은 더 뉴 그랜저로 고정. 기본 실버 외장, 화이트 중심 UI. 공식 색상 참고. 실내외 3D와 주행 중 대시보드 앱 화면이 필요하다.
- 실제 현대 CAD/스캔 데이터는 없다. 사진 기반 절차적 모델을 정확한 실차 복제/실측이라고 설명하지 않는다.
- 서브에이전트 사용하지 않는다. 요청 없는 커밋/푸시/APK 외부 공유 금지.
- 비밀 값(API 키, VIN, 에뮬레이터 gRPC 토큰, PIN)은 출력/기록 금지. `local.properties` 전체를 읽거나 답변에 붙이지 않는다.
- PC 마우스 자동화 금지. 실물 태블릿 캡처는 별도 확인 후 우리 앱이 전면일 때만. 이번 검증은 직접 실행한 테스트 폰 AVD의 앱 화면만 사용.
- Pleos 에뮬레이터에 `adb reboot` 금지. 일반 테스트 폰 AVD와 혼동하지 말 것.
- 저장소는 Git 관리 중이다. `.git`을 덮어쓰거나 기존 작업을 되돌리지 않는다.
- 2026-11-11: 에뮬레이터는 PC 성능을 많이 먹으니 쓰지 말 것(사용자 지시). 화면 확인은 아래 JVM 미리보기로 한다. 다시 쓰려면 먼저 물어본다.
- 3D 표현 요구: 각진 느낌 없이 광택, 실내도 실제 질감. 기본 실버 외장 + 화이트 톤 실내. 실제 그랜저 색상 라인업만(가짜 색 금지).

## 2026-11-11 실내·햇빛 예고·시점 조작 추가

최신 결과와 캡처: `design-previews/grandeur-upgrade/cabin-lighting/RESULTS.md`.
운전석·실내 시점은 드래그(좌우/상하), 핀치(렌즈 확대/축소), 시점 초기화를 지원한다. 카메라는 CHASE / DRIVER / LOUNGE / CABIN 순서다.
`CameraMotion`과 `CameraGestures`가 메인 실내 카드 및 차량 시각 모드의 조작을 공유한다. 운전석/LOUNGE에서는 눈 위치를 고정하고 보는 방향만 바꾼다.
시각 모드의 실내 설정에서 루프 6구역·후석 블라인드 3개·앰비언트 기본색을 조작한다. 짧은 화면에서는 설정 영역을 스크롤한다.

- `route/TunnelLightPredictor.kt`: 실제 경로·현재 속도·미래 태양/차량 방위·터널 밖 지형/건물 차광·착석자 노출을 확인한다. 터널 밖 직사광까지 10초 이하이면 방향별 예고를 만든다. 정차/속도 미수신/야간에는 예고하지 않는다.
- `cabin/AmbientLighting.kt`: 방향 가중치, 부드러운 앰버 증가, 남은 시간. `VehicleScene` → `SceneLook` → GL/JVM 렌더러 모두 같은 상태를 쓴다.
- `GrandeurCabinDetails.kt`: 루프 구획 프레임, 간접조명, 블라인드 카세트/상단바. 기존 차체 형상은 유지한다. 투명면 중첩은 `GrandeurBody.glassShell`의 격자 뼈대를 볼록하게 유지해 보수했다.
- 햇빛 그림자는 실제 고도/방위를 따른다(수치 안정성만 0.2도 제한). 터널은 직사광과 그림자를 끄고 실내를 어둡게 한다. 햇빛의 창/루프/블라인드 통과 판정도 유지한다.
- 앰비언트 **실차 출력 API는 연결하지 않았다**. 현재 연결된 것은 예측 및 화면 시각화다. 임의 차량 속성 ID를 추가하지 말 것. 루프/커튼 수동 미리보기도 실차 명령을 보내지 않는다.

## 2026-11-11 앞선 외관 마무리 상태

Fable의 `GrandeurBody`·`GrandeurExterior`·`GrandeurWheels`가 실제 사용 모델이다. 차체는 보존했고, 후면 격자의 빈 면·실내 돌출·베벨 재계산을 보수했다.
완성 메시/AO는 `assets/models/`에 압축해 포함한다. 형상 소스를 바꾼 뒤 `sh tools/bake-model.sh`로 갱신한다.
소스 지문이 다르면 앱은 오래된 에셋을 무시한다. `PROGRESS.md` 마지막 항목 및 `design-previews/grandeur-upgrade/final/RESULTS.md`를 먼저 읽는다.
에뮬레이터 사용 보류는 그대로다. 최신 화면은 WebGL 캡처이며 실기기 캡처가 아니다.

## 1. 현재 기능

- 메인: 실제 그랜저 메시를 외관/실내 절개/좌석 시점으로 표시. 외관 드래그 회전, 해 방향 표시, 좌석별 노출 상태, 차광 권고 미리보기.
- 외장: 공식 10색 + 캘리그래피 블랙 잉크 2종. 기본 에어로 실버 메탈릭. 내장: 공식 6종(블랙/라이트 그레이 투톤 기본, 브라운/라이트 그레이 투톤, 인디고/브라운 투톤, 버건디 원톤, 브라운 원톤, 블랙 모노톤). 블랙 잉크는 블랙 모노톤만. 색 값은 사진 기반 근사.
- 메인 왼쪽 아래 [차량 시각 모드][주행 시작]. 시각 모드 버튼은 주행 화면을 열고 바로 시뮬레이션으로 들어간다(`EXTRA_VISUAL`).
- 차종 선택 팝업을 색상/실내 마감 선택기로 교체. `SharedPreferences("grandeur")`에 `paint`, `interior` 저장. 주행 Activity에도 같은 값을 전달.
- 주행: 기존 실제 경로/지형 Canvas 장면 위에 GPU 차량을 표시. 오른쪽 좌석 카드에도 동일한 모델을 사용.
- 햇빛 안내: 기존 DriveForecast 예보 유지. SunCareAdvisor의 선바이저·스마트 비전 루프·후석 커튼 권고 추가.
- 차량 시각 모드: 외부 추적, 운전석, 실내(LOUNGE), 전체 절개 카메라. 실제 앱의 주행 화면을 17인치 디스플레이 표면에 0.5초마다 캡처하여 표시. 재생/정지, 차광 권고 및 수동 실내 미리보기 지원.
- 시각 모드는 **경로 계획 속도를 이용한 명시적인 데모**다. 일반 주행 모드에 가상 속도를 주입하지 않는다. 닫으면 진입 전 거리/시각으로 복원한다. Activity 재생성 시 카메라·정지·거리·시각을 복원한다.
- 루프/커튼/선바이저 미리보기는 렌더링 상태이며 실제 차량 제어 명령을 보내지 않는다.

## 2. 코드 지도

- `model3d/GrandeurModel.kt`: 사진 기반 절차적 메시(외장·실내·유리·좌석·휠·램프·스크린·커튼·바이저·엠블럼). `model`(lazy), `prepareAsync()`, `useCache()`, `floor`, `sky`, `timings`.
- `model3d/Finish.kt`: `Paint`(외장, `Coat`), `Interior`(내장 6종, `resolve`/`allowed`), `AMBIENT_WHITE`.
- `model3d/Mesh.kt`: 위치3/법선3/UV2/AO 앞·뒤 2 = STRIDE 10. 비인덱스 삼각형, 좌표계 x 앞/y 왼쪽/z 위.
- `model3d/Occlusion.kt`: 꼭짓점 AO 굽기(3 cm 복셀). `model3d/ModelCache.kt`: 완성 모델을 앱 캐시 파일로 저장/로드(설치 시각이 키).
- `model3d/VehicleScene.kt`: GL 스레드에 넘기는 불변 상태. `style(part)` → `PartStyle`(색, 종류, 투명도, 실내 햇빛 여부, 좌석 강조).
- `model3d/SceneLook.kt`: 장면 → 셰이더 입력(해 방향, 루프·커튼·바이저, 재질 수치, 바퀴 회전, 배경 역톤매핑). GL과 JVM 미리보기가 공유.
- `model3d/CameraRig.kt`: `Mat4`, 카메라별 시점(외관 망원, 추적, 실내, 탑, 내비, 운전석). 오버레이 투영에도 쓴다.
- `model3d/GrandeurShader.kt`: GLSL ES 1.00. 실내 햇빛 판정 `cabinSun` 은 `CabinSunModel.exitWindow` 와 같은 식(테스트로 일치 확인).
- `ui/GrandeurView.kt`: TextureView + EGL14 + GLES2. 각 surface 전용 렌더 스레드, 변경 때만 프레임 요청. VBO/프로그램/텍스처를 GL 스레드에서 생성/해제. 여러 뷰가 공존하므로 EGL display 참조 수를 공유한다.
- 셰이더: 선형 조명 + ACES 톤매핑, 스튜디오/야외 환경 반사, 메탈릭·펄·매트 도장(클리어코트), 유리 프레넬, 크롬, 헤어라인 알루미늄, 가죽 결·퀼팅·타공, 우드 결, 고무, 직물, 꼭짓점 AO, 스텐실 바닥 그림자(해 방향), 하늘 돔과 해 원반. 투명 파트는 중심거리 기준 정렬. 바퀴 회전은 이동거리/반지름.
- `GrandeurView.backdrop`: 메인 0xFFF2F3F5, 탑뷰·내비 차 0(투명), 시각 모드 0xFFE9EEF4. `cluster(bitmap)`: 9.9인치 클러스터(시각 모드에서 속도·시각·안내).
- `ui/GrandeurCabinView.kt`: 메인 카드와 해/좌석 오버레이, 외관/실내/좌석 버튼.
- `ui/GrandeurTopView.kt`: 주행 좌석용 GL 뷰. 기존 `CabinTopView`의 색상 유틸은 계속 사용.
- `ui/VehicleModeView.kt`: 전체 화면 시뮬레이션 UI. 주행 화면 캡처 대상 밖에 배치해서 재귀를 방지.
- `DrivingActivity.kt`: 주행 상태, 시각 모드 상태 보존, `captureDashboard()`. `driveRoot.draw(Canvas)` 후 TextureView 두 개를 `getBitmap`으로 합성한다. 다른 앱/화면을 캡처하지 않는다.
- `route/VisualPlayback.kt`: 계획 구간 속도, 명시적 데모/정지 정책. 실제 속도 연동 로직은 기존 `SpeedRoutePlayback` 유지.
- `cabin/SunCare.kt`: Fable이 만든 루프/커튼/바이저 권고. 실차 제어와 별개.
- 기존 `CabinView.kt`, `CabinTopView.kt`: 레거시 Canvas 구현. 신규 화면에서는 각각 Grandeur 뷰 사용. 원본 참고용으로 남김.

## 3. 검증/실행

```sh
sh gradlew :app:assembleDebug :app:testDebugUnitTest --offline --no-daemon --max-workers=2 --console=plain
sh gradlew :app:assembleDebugAndroidTest --offline --no-daemon --max-workers=2 --console=plain
```

- `gradlew`에 실행권한이 없으므로 `sh gradlew` 사용.
- APK: `app/build/outputs/apk/debug/app-debug.apk`. 로컬 전용, API 설정이 포함될 수 있으므로 공개하지 않는다.
- JVM 보고서: `app/build/reports/tests/testDebugUnitTest/index.html`.
- 신규 JVM 검사: `VehicleSceneTest`, `VisualPlaybackTest`, `GrandeurShaderTest`(셰이더 소스 덤프 + 실내 햇빛 8000건 일치), `ModelCacheTest`.
- **에뮬레이터 없이 화면 확인**: `GRANDEUR_PREVIEW=1 sh ./gradlew :app:testDebugUnitTest --tests '*GrandeurRenderPreviewTest*'` → `app/build/model-preview/render-*.png`.
  `test/.../model3d/ShaderPort.kt`·`PreviewRenderer.kt` 가 GL 과 같은 계산을 JVM 에서 한다. 셰이더를 고치면 ShaderPort 도 같이 고친다.
  GLSL 문법: 단위 테스트가 남긴 `app/build/shaders/grandeur.{vert,frag}` 를 `~/Library/Android/sdk/emulator/lib64/vulkan/glslangValidator`(사본에 실행 권한)로 검사. 기존 `GrandeurSunCareTest`, `GrandeurModelTest`, 경로/태양/차량 테스트 유지.
- **웹 미리보기(에뮬레이터 대신 먼저)**: `tools/web-preview/README.md`. `GRANDEUR_WEB=1 ... --tests '*WebPreviewExportTest*'` 로 데이터를 만들고
  `python3 -m http.server 8765` + `shot.sh` 로 캡처. 3D 는 앱 셰이더를 WebGL 로 그대로 쓴다. 화면 배치를 바꾸면 `app.html` 도 같이 바꾼다.
- 실행 검사: `GrandeurExperienceTest`. 실제 EGL 프레임 유무, 3개 메인 시점, 주행 이동/일시정지/복귀, Activity 재생성, 운전석 스크린과 실내/외부 캡처.
- 테스트 캡처 원본: 기기 앱 외부 files의 `grandeur-validation/`. 저장소 검증 결과: `design-previews/grandeur-upgrade/`.
- 검증 결과와 확인하지 못한 사항은 해당 폴더 `RESULTS.md`를 기준으로 판단한다. 단위 테스트 통과만으로 화면 품질을 보장하지 않는다.

## 4. 의도적으로 남긴 정확성 한계

- 공식 소개: https://www.hyundai.com/kr/ko/e/vehicles/the-new-grandeur/intro
- 기존 참고 자료: `design-previews/grandeur-ref/`. 사진으로 형상/색을 근사했으며, 제작사 CAD/재질 측정값/실내 실측 데이터는 사용하지 않았다.
- Fable이 둔 차체 치수 5035/1880/1460/2895mm는 기존 카탈로그 기반이다. 새 모델 제원 검증과 구분해야 한다.
- 스마트 비전 루프 6구역 중 3행×2열 배치는 가정이다. 실제 부품 좌표/차광율/선팅/좌석 위치를 측정하지 않았다.
- 스튜디오 반사는 셰이더 근사다. HDR 환경맵, 스캔 가죽 텍스처, 광선 추적 반사 또는 실차 CAD급 광학 재현이 아니다.
- 차량 시각 모드의 외부 도로는 움직이는 차선의 간단한 3D 장면이다. 기존 주행 화면은 실제 저장 경로/지형을 표시하지만, 외부 시뮬레이션 도로의 굴곡·건물까지 실세계와 동일하지 않다.
- 주행 위치는 수신 속도를 저장 경로에 적분한 시뮬레이션이며 GPS/TBT 내비게이션이 아니다. 지도/교통 온라인 데이터가 없으면 기존 오프라인 경로 분석을 사용한다.
- Pleos 실차/태블릿 속도·좌석 중계 및 스마트 글라스 구동은 이번 일반 Android AVD 검증과 별도다.

## 5. 다음 작업자가 이어갈 순서

1. `PROGRESS.md`, `design-previews/grandeur-upgrade/RESULTS.md`와 실제 캡처를 확인한다.
2. 소스 변경 후 위 빌드/테스트를 실행한다. 에뮬레이터가 무거우면 Gradle과 과도하게 병렬 실행하지 않는다.
3. `GrandeurExperienceTest`를 실행해 화면과 상태 보존을 확인한다. 검증하지 않은 부분은 구분해서 기록한다.
4. 이후 모델 수정은 Fable의 곡면·사진 보정값을 보존하며 이어간다. 사용자 지시대로 구매 없이 직접 구현한다. 모델 소스 변경 시 압축 에셋도 다시 굽는다.
5. 기존 Pleos 연결/TTS/TBT/실차 차광 제어의 후속 작업은 `docs/HANDOFF-2026-11-07.md`를 참고한다.
