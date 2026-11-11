# Fable 모델 이어서 마무리한 결과

이 문서는 앞선 외관 마무리 시점의 기록이다. 이후 실내·터널 예고·시점 조작 변경과 최신 검증은 [실내 검증 결과](../cabin-lighting/RESULTS.md)를 기준으로 한다.

2026-11-11. 사진 기반 절차적 모델이며 공식 CAD/실측 모델이 아니다. 이 폴더의 PNG는 앱에서 내보낸 메시·셰이더를 사용한 **WebGL 캡처**다.

## 변경

- Fable의 차체 곡면, 사진 보정값, 외관 디테일, 휠을 유지했다.
- 후면 데크의 빈 면을 같은 곡면에서 재분할하고, 반복 절단·좌우 베벨 법선·실내 부품 돌출을 보수했다.
- Fable이 마지막에 수정한 재질 계산을 JVM 미리보기와 일치시켰다. 스튜디오의 과도한 방향성 그림자는 접지 그림자로 정리했다.
- 메인 카드의 모델 로딩·오류 안내를 보완했다.
- 메시와 AO를 APK 에셋으로 미리 담는다. 76파트, 867,819꼭짓점, 압축 5,549,170바이트. Float32·재질·바퀴 좌표를 손실 없이 보존한다.
  에셋 지문이 현재 소스와 다르면 앱은 생성 코드로 복구한다.

## 검증

- 단위 테스트 95개 중 85개 통과, 실패/오류 0, 별도 JVM 렌더 미리보기 등 조건부 10개 건너뜀.
- 후면 표면 15지점 폐쇄, 절단 후 면적 보존, 좌우 법선 독립, 꼭짓점 유한성·단위 법선, 모델 저장/복원, 실내 햇빛 8,000건 일치 검사 포함.
- 압축 에셋과 WebGL로 내보낸 각 파트의 꼭짓점 바이트가 동일하고 소스 SHA-256 지문이 맞는지 별도로 확인했다.
- `glslangValidator`: GLSL ES 1.00 vertex/fragment 모두 통과.
- 외관·후면·실내·운전석·메인 3시점·주행, 총 8화면을 캡처했다. 카메라 값 불일치 없음, 각 WebGL 컨텍스트 오류 0.
  최신 8화면 재검증 값은 `../cabin-lighting/web-validation.json`의 `reg-*` 항목에 보존한다.

- `:app:assembleDebug` 및 `:app:assembleDebugAndroidTest` 최종 빌드 통과. Android 실행 테스트 APK는 **컴파일만** 했으며 기기에 설치·실행하지 않았다.
- `tools/verify-model-apk.py`: 실제 APK의 모델 파일명·압축 바이트·소스 지문 대조 통과. AAPT의 `.gz` 자동 해제를 피하도록 압축 파일명은 `grandeur.mesh`를 사용한다.
- 완성 APK: `app/build/outputs/apk/debug/app-debug.apk` (로컬 보관용). 전체 단위 테스트 요약은 `unit-tests.json`.

## 다시 확인하기

저장소 루트에서 `sh tools/bake-model.sh`로 메시 에셋과 APK를 갱신한다.
웹 데이터는 `GRANDEUR_WEB=1 sh gradlew :app:testDebugUnitTest --tests '*WebPreviewExportTest*'`로 내보낸다.
`tools/web-preview`에서 로컬 서버를 띄운 뒤 `node review.mjs`로 이 폴더의 캡처를 갱신한다.

## 확인 범위

에뮬레이터는 기존 사용자 지시대로 사용하지 않았다. 실제 기기의 EGL 동작·GPU 성능·터치·차량 연결은 이번 검증에 포함하지 않았다.
웹 주행 도로·지도·문구는 배치 확인용 표본이다. 모델 로딩 안내는 Android 소스에 적용했고 실제 기기 캡처로 확인하지 않았다.
