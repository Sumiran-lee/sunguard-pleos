# 웹 미리보기 (에뮬레이터 없이 화면 확인)

앱 화면을 브라우저에 같은 크기(1 CSS px = 1 dp)로 띄워 배치·3D 를 확인한다. 바꾼 점은 앱 코드에도 똑같이 옮긴다.

- 3D: `grandeur.js` 가 `GrandeurView.Renderer.draw` 를 WebGL1 로 그대로 옮긴 것. 셰이더 원문·메시·파트별 재질 값은
  `data/` 에서 읽는다(앱 코드가 계산한 값 그대로, JS 로 다시 계산하지 않음). 카메라 식(`CameraRig.rig`, 화면비 맞춤, 여백 `Inset`)만
  JS 로 옮겼고, `render.html` 이 코틀린이 내보낸 리그와 같은지 검사해 다르면 화면 왼쪽 아래에 `RIG MISMATCH` 를 쓴다.
- 화면: `app.html?screen=main|drive|visual&w=..&h=..` (메인 3D 카드 `cam=EXTERIOR|CABIN|TOP`, `protect=1`, 시각 모드 `vcam=CHASE|DRIVER|CABIN`).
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
