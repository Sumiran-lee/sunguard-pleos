# 웹 미리보기 (에뮬레이터 없이 화면 확인)

앱 화면을 브라우저에 같은 크기(1 CSS px = 1 dp)로 띄워 배치·3D 를 확인한다. 바꾼 점은 앱 코드에도 똑같이 옮긴다.

- 3D: `grandeur.js` 가 `GrandeurView.Renderer.draw` 를 WebGL1 로 그대로 옮긴 것. 셰이더 원문·메시·파트별 재질 값은
  `data/` 에서 읽는다(앱 코드가 계산한 값 그대로, JS 로 다시 계산하지 않음). 카메라 식(`CameraRig.rig`, 화면비 맞춤, 여백 `Inset`)만
  JS 로 옮겼고, `render.html` 이 코틀린이 내보낸 리그와 같은지 검사해 다르면 화면 왼쪽 아래에 `RIG MISMATCH` 를 쓴다.
- 화면: `app.html?screen=main|drive|visual&w=..&h=..` (메인 3D 카드 `cam=EXTERIOR|CABIN|TOP`, `protect=1`, 시각 모드 `vcam=CHASE|DRIVER|LOUNGE|CABIN`).
  지도는 단순 그림(지도 타일 키를 쓰지 않음). 문구는 표본(여의도 → 잠실, 07:30).
- 앱과 연결된 식: `MainActivity.layoutStage`/`updateCabinSafeArea`, `GrandeurCabinView`(탭·스위치·좌석 핀), `VehicleModeView`, 주행 화면 왼쪽 아래 줄.

## 쓰는 법

```sh
# 1) 데이터 만들기(모델·셰이더·장면). 모델·셰이더·VehicleScene 을 바꾸면 다시
GRANDEUR_WEB=1 sh ./gradlew :app:testDebugUnitTest --tests '*WebPreviewExportTest*'
# 2) 서버
cd tools/web-preview && python3 -m http.server 8765 --bind 127.0.0.1
# 3) 브라우저로 http://127.0.0.1:8765/ 또는 캡처
./shot.sh "app.html?screen=main&cam=CABIN" main.png 1280 800      # → shots/main.png
```

`data/`, `shots/` 는 만들어지는 파일이라 git 에 넣지 않는다. `visual` 화면은 `shots/drive.png`(주행 화면 캡처)가 있으면 17인치 화면 텍스처로 쓴다.

## 한계

- 데스크톱 GPU(ANGLE)라 차량 GPU 의 mediump 정밀도·성능은 확인하지 못한다. `perf.html` 은 상대 비교용.
- 글꼴은 Roboto + Noto Sans KR(구글 폰트). 실제 기기 글꼴과 줄바꿈이 조금 다를 수 있다.
- 실기기 캡처를 대신하지 않는다.

## 이어서 다듬은 모델 검증

- `node review.mjs` (이 폴더에서 실행): 별도 헤드리스 Chrome 프로필로 외관·후면·실내·운전석·메인 3시점·주행 화면을 캡처한다.
  카메라 일치와 WebGL 오류를 확인하고 `design-previews/grandeur-upgrade/final/`에 PNG 및 `web-validation.json`을 남긴다.
- APK에 넣는 모델은 `sh tools/bake-model.sh` (저장소 루트)로 갱신한다. 압축 파일은 원래 Float32 꼭짓점·재질·AO를 그대로 보존한다.
  소스 지문이 다른 에셋은 앱이 무시하고 소스에서 새 모델을 만든다.
  `python3 tools/verify-model-apk.py`는 실제 APK 안의 파일명·압축 바이트·소스 지문까지 대조한다.
- `render.html?hide=in:,seat:&flat=1`은 겹치는 파트를 찾기 위한 디버그 보기다. 앱 화면에는 적용하지 않는다.

## 실내·터널 예고 확인

- `app.html?screen=visual&vcam=LOUNGE&tunnel=1&settings=1&w=1280&h=800`: 방향별 앰버 예고와 루프/블라인드 설정. 드래그·핀치·휠 확대, 시점 초기화 가능.
- `render.html?scene=lounge&pitch=18`: 투명 루프 6구역. `scene=lounge-protect`: 불투명 루프와 후석 블라인드.
- `scene=tunnel-cue-10|tunnel-cue-3|tunnel-exit`: 같은 시점에서 예고 강도와 출구 후 햇빛을 비교한다. 웹 시간은 고정 표본이며 앱의 예측 로직은 단위 테스트로 확인한다.
- `REVIEW_OUT=../../design-previews/grandeur-upgrade/cabin-lighting REVIEW_TOUCH=1 node review.mjs 'interactive=app.html?screen=visual&vcam=LOUNGE&tunnel=1&settings=1&w=1280&h=800'`: 브라우저 터치 이벤트로 드래그·핀치·초기화·루프·블라인드 상태를 검사한다. 실제 Android 터치 검증과 구분한다.

## 주차 모드

- `parking.html?lot=mart|park|downtown&state=overview|parking|done&t=12&w=1280&h=800`: `ParkingActivity` 화면. 데이터 `data/parking.json` 은
  `GRANDEUR_WEB=1 sh ./gradlew :app:testDebugUnitTest --tests '*ParkingWebExportTest*'` 가 앱 코드(추천·경로·그림자 모양)로 만든다. 표본 시각 2026-11-12 14:20, 2시간.
- 차 그림은 `scenes.json` 의 `park-<도장코드>` 장면(WebPreviewExportTest)을 위에서 그린다.
- `design.html`: 디자인 확인 모음(썸네일은 `REVIEW_OUT=shots/design node review.mjs ...` 로 만든다). `parking.html?tools=1` 은 화면 아래 조작 막대.
- 질감·나무 그림 다시 만들기: `PARKING_ART=1 sh ./gradlew :app:testDebugUnitTest --tests '*ParkingArtBakeTest*'` → 앱 에셋, 내보내기 때 `data/parking/` 로 복사.
