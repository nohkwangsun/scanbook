# 스캔북 (ScanBook)

📲 **[APK 다운로드 (최신 빌드)](https://github.com/nohkwangsun/scanbook/releases/download/latest/scanbook.apk)** — 로그인 불필요
`https://github.com/nohkwangsun/scanbook/releases/download/latest/scanbook.apk`
(처음 설치할 때 폰에서 '출처를 알 수 없는 앱 설치' 허용이 필요합니다. push 마다 자동으로 새 빌드로 교체됩니다.)

가볍게 책을 스캔해 PDF 로 만드는 안드로이드 앱. 촬영 중에는 **사진 저장만** 하고, 무거운 처리는 따로 실행합니다.

## 3단계
1. **촬영** — 책 이름을 정하고 연속 촬영. 옵션: 자동 촬영(흔들림 감지 + 초점 확인 + 페이지 넘김 감지).
2. **보정** — 원하는 페이지만 골라 자동 크롭 / 원근 보정 / 흑백을 옵션으로 적용 (곡면 보정은 준비 중).
3. **일괄 변환** — 원하는 책(디렉토리)만 골라 PDF 생성. 보정본이 있으면 보정본, 없으면 원본 사용.

## 저장 구조
`Android/data/com.scanbook/files/books/<책이름>/` (파일 관리자/USB 로 접근 가능)
```
raw/0001.jpg …    원본 (촬영)
fixed/0001.jpg …  보정본 (원본과 같은 파일명으로 1:1 연관)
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
