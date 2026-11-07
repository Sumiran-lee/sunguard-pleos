# 별도 주행 화면

기존 MainActivity의 **주행 시작**은 이제 기존 화면을 재생하거나 지도를 확대하는 대신, **DrivingActivity를 새로 연다.**

- 왼쪽: 차를 따라가는 3D 도로·지형·건물 장면.
- 오른쪽: 실제 굽은 도로 형상을 따르는 경로 지도와 현재 위치.
- 위: 다음 회전까지의 거리와 방향, 목적지, 주행 종료.
- 아래: 차량에서 수신한 km/h, 정차/연결 상태, 남은 거리, 일시정지/계속.
- 두 장면은 동일한 거리 좌표로 갱신한다. 손으로 경로 위치를 바꾸는 기능은 주행 화면에서 사용하지 않는다.

## 실제 기기 확인

`results.json`:

1. 기존 화면 버튼을 직접 터치하면 별도의 DrivingActivity가 Resumed가 됨 (`activity-transition.txt`).
2. 실제 에뮬레이터 속도 60km/h를 AAOS 차량 API로 받아 2D 위치와 3D 장면이 함께 이동.
3. 속도 0km/h에서 두 장면의 거리 갱신 정지.

`pause-exit-results.json`:

4. 차량 입력 속도가 40km/h여도 일시정지 버튼으로 지도/지형 이동을 멈춤.
5. 주행 계속으로 같은 지점에서 다시 이동.
6. 주행 종료를 누르면 원래 MainActivity로 복귀.

빌드와 기존 단위 테스트 성공. 속도 전달과 초기화/복구 검증은 이전 `design-previews/drive/` 자료에 보존했다.

## 영상

- `navigation-first-preview.mp4`: 먼저 전달한 첫 구동 영상. 오른쪽 지도 경로의 직선 표시를 보완하기 전 버전이다.
- `navigation-driving-final.mp4`: **최종 영상.** 별도 주행 화면으로 전환하고, 높이를 조정한 3D 카메라에서 도로·주변 건물이 이동하며, 속도 0에서 멈추는 실제 태블릿 녹화의 압축본. 마지막 카메라 변경 후 새 화면 전환·이동·정차를 다시 확인했다.
- `navigation-terrain-demo.mp4`: 카메라 높이를 조정하기 전 중간 영상.
- `navigation-terrain-original.mp4`: ADB screenrecord 원본.
- `new-navigation-screen.png`, `terrain-driving.png`, `navigation-stopped.png`: 실제 태블릿 캡처.

## 데이터 범위

여의도역 인근 → 여의나루역 인근 약 1.6km의 고정 경로 시뮬레이션이다. 속도는 실제 에뮬레이터의 현재 속도 속성(AAOS), 탑승 정보는 Pleos SDK에서 받는다. 위치는 속도를 적분해 고정 경로 위에서 계산하며 실제 GPS 안내를 대체하지 않는다. 회전 안내는 경로의 방향 변화로 계산한다. 3D 지형은 Copernicus DEM, 건물은 국토교통부/브이월드 자료의 단순 입체 표현이다.
