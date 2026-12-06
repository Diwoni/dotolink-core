<!-- copied from perf/results/campaigns/before-min-20261130T055423Z (raw results are gitignored) -->
# campaign before-min-20261130T055423Z

median (min..max) over repetitions. Same seeded inputs in every run.

| metric | before-c1-g4 / burst100 | before-c4-g4 / burst100 |
|---|---:|---:|
| elapsed (first accept->last complete) s | 650.79 (650.79..650.79) | 504.78 (504.35..512.27) |
| throughput jobs/min | 9.22 (9.22..9.22) | 11.89 (11.71..11.90) |
| E2E p50 s | 323.01 (323.01..323.01) | 259.86 (255.38..262.66) |
| E2E p95 s | 624.16 (624.16..624.16) | 482.03 (478.90..485.95) |
| queue wait (accept->claim) p50 s | 311.76 (311.76..311.76) | 250.15 (249.98..250.72) |
| queue wait (accept->claim) p95 s | 618.63 (618.63..618.63) | 473.34 (473.13..473.90) |
| accept->publish p50 s | 247.98 (247.98..247.98) | 250.15 (249.97..250.71) |
| accept->publish p95 s | 471.18 (471.18..471.18) | 473.34 (473.13..473.89) |
| publish->claim p50 s | 63.77 (63.77..63.77) | 0.00 (0.00..0.00) |
| dispatch->complete p50 s | 5.24 (5.24..5.24) | 5.23 (5.23..5.24) |
| relay publish interval p50 s | 5.01 (5.01..5.01) | 5.01 (5.01..5.01) |
| job start (claim) interval p50 s | 5.25 (5.25..5.25) | 5.01 (5.01..5.01) |
| peak jobs in processing | 1 (1..1) | 3 (3..3) |
| gemini max concurrent | 1 (1..1) | 2 (2..2) |
| apify max concurrent | 1 (1..1) | 2 (1..2) |
| naver_local max concurrent | 1 (1..1) | 1 (1..1) |
| instagram max concurrent | 1 (1..1) | 1 (1..1) |
| gemini permit wait mean s | 0.00 (0.00..0.00) | 0.00 (0.00..0.00) |
| gemini permit wait max s | 0.00 (0.00..0.00) | 0.00 (0.00..0.00) |
| apify permit wait mean s | 0.00 (0.00..0.00) | 0.00 (0.00..0.00) |
| naver_local permit wait mean s | 0.00 (0.00..0.00) | 0.00 (0.00..0.00) |
| rejected | 0 (0..0) | 0 (0..0) |
| failed | 0 (0..0) | 0 (0..0) |
| unfinished | 0 (0..0) | 0 (0..0) |
| db statement calls (app roles) | 47498 (47498..47498) | 42237 (42124..42384) |
| db statement calls / job | 474.98 (474.98..474.98) | 422.37 (421.24..423.84) |
| worker cpu% mean | 3.30 (3.30..3.30) | 3.64 (3.60..3.88) |
| worker mem MiB max | 323.60 (323.60..323.60) | 318.80 (318.40..325.10) |
| api cpu% mean | 0.87 (0.87..0.87) | 0.99 (0.69..1.25) |
| postgres cpu% mean | 6.26 (6.26..6.26) | 6.26 (6.26..6.63) |

- 조건: C4G4 = consumer 4, Gemini permit 4 (3회) / C1G4 = consumer 1, Gemini permit 4 (1회). 100건 한꺼번에, 가짜 업체(직접 0.5초, 10% Apify 12초, Gemini 4초, Naver 장소당 0.3초), 시드 고정 입력, 워밍업 5건 제외.
- 측정 스택 설정: 접수 한도 해제, 인증 DB 연결 대기 2초(풀 5 유지).
- 첫 시도(before-min-20261130T054058Z)는 DB 연결 대기 0.5초 때문에 거절 5건이 나와 무효 처리했다.
