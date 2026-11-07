# 차양 및 좌석 SDK 실기 검증 결과

검증일: 2026-11-03 (KST). 장치 화면/원본 로그 시각은 에뮬레이터 시간 설정을 따른다.

## 환경과 판정 기준

- Pleos Connect v2.1.0 / Android 14 / Vehicle SDK 2.3.2 / Vehicle Service 2.3.22.
- 실제 앱이 SDK를 호출했다. 콘솔 API는 가상 차량 센서 입력 및 테스트 시뮬레이터 활성화에만 사용했다.
- 요청 완료 콜백만으로 작동 성공을 판정하지 않았다. 이후 SDK 조회값과 앱 화면을 확인했다.
- SDK 콜백 값을 앱의 기존 RelayServer에서 읽어 콘솔 입력과 대조했다. 가짜 수신값을 앱 상태에 직접 주입하지 않았다.
- 루팅, 시스템 파티션 수정, 비공개 SDK 호출, 실제 차량 제어는 하지 않았다.

## 최종 결과

| 기능 | 시험 | 결과 |
|---|---|---|
| 옆 창문 블라인드 | 4개 영역, FORWARD/STOP/BACKWARD/STOP, 명령 후 1·3·10초 조회, 위치 알림 구독 | 지원/명령 응답은 성공하지만 모든 위치가 0으로 유지. 실제 이동 미확인 |
| 스마트 글라스 | 전원·농도·구역 capability, 전원 읽기, ON/OFF, 루프 1/2 구성 조회 | capability는 ERROR_NOT_SUPPORTED_PROPERTY. 전원 0x21200534와 구성 0x23411009는 차량 속성 목록에 없음 |
| 선루프 안쪽 차양막 | ROOF_TOP_1/2에서 공개 Window 블라인드 읽기 및 FORWARD/BACKWARD/STOP | 영역 0x10000/0x20000이 WINDOW_BLIND_POS/MOVE에서 미지원 |
| 좌석 감지 | 4개 콘솔 입력 좌석의 탑승/빈 좌석 왕복, 모두 빈 상태, 다인 탑승 2패턴 | 보정 후 11개 시나리오 모두 통과. 실제 앱 좌석 표시도 일치 |
| 일반 창문 (비교 시험) | 우측 후석 창문 0→10, 3초 뒤 조회, 0으로 복원 후 조회 | 활성 시뮬레이터 연결 조건에서 0→10→0 확인 |

## 수정한 부분

Vehicle 2.3.2 소스의 좌석 변환은 `value == 1`을 true로 처리한다. 이 AVD의 원본 상태는 Android enum의 VACANT=1, OCCUPIED=2이므로 콘솔의 Empty/Occupied와 SDK Boolean이 반대였다.

`SeatOccupancyDecode`에 확인된 AVD fingerprint 하나에만 적용하는 호환 보정을 추가했다. 실차와 다른 에뮬레이터 버전의 SDK 값은 바꾸지 않는다. SDK Boolean이 이미 UNKNOWN 상태를 false로 축약하므로, 이 보정으로 UNKNOWN까지 복구할 수는 없다. 실차용 해결책은 SDK의 올바른 enum 변환 지원이다.

공조/차량 시뮬레이터는 콘솔 클라이언트 연결이 살아 있어야 활성화된다. 로컬 테스트 세션을 유지하고 DDS 연결 상태가 true임을 확인했다. 이 조건에서 일반 창문은 동작하므로 앞선 비활성 조건의 일반 창문 실패 판정은 정정한다. 블라인드는 활성 조건에서도 위치가 바뀌지 않았다.

## 범위와 한계

- 에뮬레이터 설정에 SUNROOF_SUNSHADE_MOVE/POS 정의는 존재한다. 하지만 확인한 공개 SDK에는 이 별도 속성용 메서드가 없고, Window 블라인드 API는 다른 속성으로 연결된다. 해당 내부 속성을 비공개 경로로 직접 조작하지 않았다.
- 좌석 SDK는 5좌석을 반환하지만 제공 콘솔은 운전석·조수석·2열 좌·우 4곳만 입력한다. 2열 중앙은 수신값 확인까지만 했고 탑승/하차 입력 왕복 시험은 하지 않았다. 3열은 이 이미지에서 검증하지 않았다.
- 첫 실행에서는 SDK 첫 값 수신이 15초 기준을 넘어서 초기 빈 좌석 케이스가 시간 초과했다. 그 기록은 seat-results-first-startup.json에 보존했다. SDK 값 수신 준비를 기다리는 조건으로 다시 실행한 11개 케이스는 전부 통과했다. 첫 수신 전 데이터를 확정 상태로 해석해서는 안 된다.
- 공식 샘플 앱은 이번 세션에서 별도 설치·실행하지 않았다. 공개 README의 기준 호출 흐름과 상태 재조회 결과를 비교했다.
- 로컬 브라우저 도구가 비활성화되어 콘솔 UI 자동 조작 대신, 콘솔 페이지가 사용하는 로컬 HTTP 테스트 인터페이스를 사용했다. Work 브라우저 설정은 변경하지 않았다.

## 대안

1. 현재 제출물: 실제 SDK 탑승 좌석 + 내비 경로를 사용해 좌석별 햇빛 노출을 계산하고 차양 조작을 안내한다. 실제 SDK 제어 자체의 시연이 필요하면 검증된 일반 창문 제어를 별도 예제로 보여줄 수 있으나, 이를 차양막 동작이라고 표시하면 안 된다.
2. 확장 계획: 차양 기능 capability/허용 범위를 확인하는 구조로 설계하고 지원 차량에서만 자동 제어한다. 미지원 환경에서는 안내로 전환한다.
3. 주최 측에 요청할 사항: 블라인드 명령 후 실제 위치 갱신을 지원하는 AVD/설정, 스마트 글라스 지원 이미지, 전동 루프 차양막의 공개 SDK API 및 지원 차종·권한 범위. 해당 환경이 제공되기 전에는 실제 자동 차양 완료를 주장할 수 없다.

## 증거

- [블라인드 활성 환경 로그](blinds-active-log.txt), [화면](blinds-active.png)
- [스마트 글라스·루프 차양막 로그](smart-glass-roof-log.txt), [화면](smart-glass-roof.png)
- [좌석 11개 시나리오 결과](seat-results.json), [실제 SDK 콜백 로그](seat-sdk-log.txt)
- [운전석+2열 우측](seat-driver-rear-right.png), [조수석+2열 좌측](seat-passenger-rear-left.png)
- 빌드 및 단위 테스트: BUILD SUCCESSFUL, 46개 중 45개 통과 / 실패 0 / 건너뜀 1.

재현 스크립트: tools/verify_blinds_active.py, tools/verify_shade_seats.py.

공식 근거:
- https://github.com/Pleos-Playground/pleos-sample-vehicle-app (요청 완료와 실제 값 변화 구분, 공개 기준 호출 흐름)
- https://document.pleos.ai/docs/pleos-only/app-test-guide/virtual-console-guide (지원되는 콘솔 센서 입력)
- https://android.googlesource.com/platform/packages/services/Car/+/master/car-lib/src/android/car/VehicleSeatOccupancyState.java (VACANT=1, OCCUPIED=2)
