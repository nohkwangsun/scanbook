# 스캔북 (ScanBook)

📲 **[APK 다운로드 (최신 빌드)](https://github.com/nohkwangsun/scanbook/releases/download/latest/scanbook.apk)** — 로그인 불필요
`https://github.com/nohkwangsun/scanbook/releases/download/latest/scanbook.apk`
(처음 설치할 때 폰에서 '출처를 알 수 없는 앱 설치' 허용이 필요합니다. push 마다 자동으로 새 빌드로 교체됩니다.)

가볍게 책을 스캔해 PDF 로 만드는 안드로이드 앱. 촬영 중에는 **사진 저장만** 하고, 무거운 처리는 따로 실행합니다.

## 3단계
1. **촬영** — 책 이름을 정하고 연속 촬영. 옵션: 자동 촬영(흔들림 감지 + 초점 확인 + 페이지 넘김 감지).
2. **책 화면(디렉토리 열기)** — 페이지 썸네일을 보고, 탭하면 한 장씩 크게 보기(좌우 넘김, 더블탭 확대, 원본/보정본 전환). 길게 눌러 페이지를 고른 뒤 **보정**(자동 크롭 / 원근 / 흑백 옵션, 곡면 보정은 준비 중; 실행마다 새 버전 v1, v2 … 로 저장되고 뷰어에서 원본/버전을 넘겨 보며 PDF 에 쓸 버전을 고름), **PDF 내보내기**(선택한 쪽만), 삭제. 아무것도 안 고르면 전체 대상.
3. **일괄 변환** — 목록 화면의 'PDF 변환'에서 원하는 책(디렉토리)만 골라 한 번에 PDF 생성. 보정본이 있으면 보정본, 없으면 원본 사용.

## 저장 구조
`Android/data/com.scanbook/files/books/<책이름>/` (파일 관리자/USB 로 접근 가능)
```
raw/0001.jpg …    원본 (촬영)
fixed/v1/0001.jpg … 보정 1회차 (원본과 같은 파일명으로 연관)
fixed/v2/0001.jpg … 보정 2회차 (실행할 때마다 새 버전 폴더, 원본/이전 버전은 보존)
use.properties     페이지별로 PDF 에 쓸 버전 (기본: 최신, 0 = 원본)
<책이름>.pdf       변환 결과
```

## 빌드
```bash
./gradlew :core:test            # 순수 로직 테스트 (PDF 작성기, 자동촬영 판정, 책 디렉토리)
./gradlew :app:assembleRelease  # APK (app/build/outputs/apk/release/)
```
Android SDK 가 없는 환경에서는 `./gradlew -PcoreOnly :core:test` 로 `core` 만 빌드합니다.
GitHub Actions(`.github/workflows/android.yml`)가 push 마다 APK 를 빌드해 아티팩트로 올립니다.

## 가볍게 만든 방법
- 촬영 중 연산 없음. 자동촬영을 켤 때만 ~160px 밝기 프레임을 최대 5fps 로 분석 (끄면 분석 유스케이스 자체를 해제).
- PDF 는 JPEG 를 재인코딩 없이 그대로 임베드 (메모리 일정, CPU 거의 없음).
- OpenCV 는 보정 단계에서만 로드, 한 페이지씩 처리 후 즉시 해제, 선택적 페이지 간 휴식.
