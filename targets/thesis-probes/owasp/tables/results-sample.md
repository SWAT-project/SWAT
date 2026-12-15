| config | n | TP | FN (of which UNKNOWN) | TN (of which UNKNOWN) | FP | TPR | FPR | score | SAFE proven |
|---|---|---|---|---|---|---|---|---|---|
| sample-sa120 | 102 | 38 | 13 (13) | 51 (27) | 0 | 0.75 | 0.00 | 0.75 | 24 |

| test | cat | real | sample-sa120 verdict (rounds, s) | context loss (first run) |
|---|---|---|---|---|
| BenchmarkTest00006 | cmdi | yes | VIOL (2, 11) | java/net/URLDecoder/decode: |
| BenchmarkTest00077 | cmdi | yes | VIOL (2, 10) | java/net/URLDecoder/decode: |
| BenchmarkTest00092 | cmdi | yes | VIOL (2, 13) | java/net/URLDecoder/decode: |
| BenchmarkTest00306 | cmdi | yes | VIOL (2, 11) | java/net/URLDecoder/decode: |
| BenchmarkTest00731 | cmdi | yes | VIOL (2, 10) | - |
| BenchmarkTest00815 | cmdi | yes | UNK (2, 91) | java/net/URLDecoder/decode: |
| BenchmarkTest01192 | cmdi | yes | VIOL (2, 8) | java/net/URLDecoder/decode: |
| BenchmarkTest01285 | cmdi | yes | VIOL (2, 11) | - |
| BenchmarkTest01363 | cmdi | yes | UNK (1, 12) | java/lang/String/<init>:, java/lang/String/getBytes:, java/util/Map/get:, org/apache/commons/codec/binary/Base64/decodeBase64:, org/apache/commons/codec/binary/Base64/encodeBase64: |
| BenchmarkTest01441 | cmdi | yes | VIOL (5, 17) | - |
| BenchmarkTest01610 | cmdi | yes | UNK (1, 21) | java/lang/String/<init>:, java/lang/String/getBytes:, org/apache/commons/codec/binary/Base64/decodeBase64:, org/apache/commons/codec/binary/Base64/encodeBase64: |
| BenchmarkTest01691 | cmdi | yes | UNK (2, 93) | java/net/URLDecoder/decode: |
| BenchmarkTest02146 | cmdi | yes | VIOL (2, 12) | - |
| BenchmarkTest02249 | cmdi | yes | VIOL (2, 11) | java/util/Map/get: |
| BenchmarkTest02334 | cmdi | yes | VIOL (5, 11) | - |
| BenchmarkTest00738 | cmdi | no | SAFE (1, 10) | - |
| BenchmarkTest00905 | cmdi | no | SAFE (1, 10) | - |
| BenchmarkTest00970 | cmdi | no | UNK (1, 9) | java/net/URLDecoder/decode: |
| BenchmarkTest01189 | cmdi | no | UNK (1, 9) | java/net/URLDecoder/decode: |
| BenchmarkTest01353 | cmdi | no | UNK (1, 9) | java/util/Map/get: |
| BenchmarkTest01794 | cmdi | no | SAFE (1, 11) | - |
| BenchmarkTest01943 | cmdi | no | UNK (1, 9) | java/net/URLDecoder/decode: |
| BenchmarkTest02242 | cmdi | no | UNK (1, 20) | java/lang/String/<init>:, java/lang/String/getBytes:, java/util/Map/get:, org/apache/commons/codec/binary/Base64/decodeBase64:, org/apache/commons/codec/binary/Base64/encodeBase64: |
| BenchmarkTest02413 | cmdi | no | SAFE (1, 10) | - |
| BenchmarkTest02428 | cmdi | no | SAFE (1, 10) | - |
| BenchmarkTest02697 | cmdi | no | SAFE (1, 9) | - |
| BenchmarkTest00045 | pathtraver | yes | VIOL (2, 17) | - |
| BenchmarkTest00360 | pathtraver | yes | UNK (1, 28) | java/io/FileInputStream/read:, java/lang/String/<init>:, java/lang/String/<init>:, java/lang/String/getBytes:, org/apache/commons/codec/binary/Base64/decodeBase64:, org/apache/commons/codec/binary/Base64/encodeBase64: |
| BenchmarkTest00363 | pathtraver | yes | VIOL (2, 14) | - |
| BenchmarkTest00698 | pathtraver | yes | VIOL (2, 14) | - |
| BenchmarkTest01029 | pathtraver | yes | VIOL (2, 14) | java/net/URLDecoder/decode: |
| BenchmarkTest01116 | pathtraver | yes | VIOL (3, 19) | java/util/Set/contains: |
| BenchmarkTest01235 | pathtraver | yes | VIOL (2, 17) | - |
| BenchmarkTest01494 | pathtraver | yes | VIOL (2, 17) | - |
| BenchmarkTest01496 | pathtraver | yes | VIOL (2, 17) | java/io/FileInputStream/read:, java/lang/String/<init>: |
| BenchmarkTest02113 | pathtraver | yes | VIOL (2, 15) | java/lang/String/<init>: |
| BenchmarkTest02205 | pathtraver | yes | VIOL (2, 17) | java/util/Map/get: |
| BenchmarkTest02567 | pathtraver | yes | UNK (2, 101) | java/net/URLDecoder/decode: |
| BenchmarkTest00063 | pathtraver | no | UNK (1, 16) | java/io/FileInputStream/read:, java/lang/String/<init>:, java/net/URLDecoder/decode: |
| BenchmarkTest00626 | pathtraver | no | SAFE (1, 14) | - |
| BenchmarkTest01118 | pathtraver | no | UNK (2, 15) | java/lang/String/<init>:, java/util/Set/contains: |
| BenchmarkTest01237 | pathtraver | no | SAFE (1, 14) | - |
| BenchmarkTest01404 | pathtraver | no | UNK (4, 36) | java/lang/String/<init>:, java/lang/String/getBytes:, org/apache/commons/codec/binary/Base64/decodeBase64:, org/apache/commons/codec/binary/Base64/encodeBase64: |
| BenchmarkTest01644 | pathtraver | no | UNK (2, 101) | java/io/FileInputStream/read:, java/lang/String/<init>:, java/net/URLDecoder/decode: |
| BenchmarkTest01834 | pathtraver | no | UNK (1, 16) | java/net/URLDecoder/decode: |
| BenchmarkTest01986 | pathtraver | no | UNK (2, 15) | java/util/Set/contains: |
| BenchmarkTest02031 | pathtraver | no | UNK (1, 16) | java/io/FileInputStream/read:, java/lang/String/<init>:, java/net/URLDecoder/decode: |
| BenchmarkTest02110 | pathtraver | no | SAFE (1, 16) | - |
| BenchmarkTest02206 | pathtraver | no | UNK (1, 13) | java/lang/String/<init>:, java/util/Map/get: |
| BenchmarkTest02301 | pathtraver | no | SAFE (4, 24) | - |
| BenchmarkTest02380 | pathtraver | no | UNK (1, 30) | java/lang/String/<init>:, java/lang/String/getBytes:, org/apache/commons/codec/binary/Base64/decodeBase64:, org/apache/commons/codec/binary/Base64/encodeBase64: |
| BenchmarkTest02464 | pathtraver | no | SAFE (1, 16) | - |
| BenchmarkTest02471 | pathtraver | no | UNK (1, 16) | java/lang/String/<init>: |
| BenchmarkTest02558 | pathtraver | no | UNK (2, 101) | java/net/URLDecoder/decode: |
| BenchmarkTest00024 | sqli | yes | VIOL (2, 13) | - |
| BenchmarkTest00102 | sqli | yes | VIOL (2, 12) | java/net/URLDecoder/decode: |
| BenchmarkTest00192 | sqli | yes | VIOL (2, 13) | java/net/URLDecoder/decode: |
| BenchmarkTest00328 | sqli | yes | VIOL (2, 12) | java/net/URLDecoder/decode: |
| BenchmarkTest00431 | sqli | yes | VIOL (2, 11) | - |
| BenchmarkTest00593 | sqli | yes | VIOL (5, 17) | - |
| BenchmarkTest00678 | sqli | yes | VIOL (2, 13) | - |
| BenchmarkTest00768 | sqli | yes | VIOL (2, 14) | - |
| BenchmarkTest00843 | sqli | yes | UNK (2, 101) | java/net/URLDecoder/decode: |
| BenchmarkTest01004 | sqli | yes | VIOL (2, 11) | java/net/URLDecoder/decode: |
| BenchmarkTest01312 | sqli | yes | VIOL (2, 15) | - |
| BenchmarkTest01473 | sqli | yes | VIOL (5, 18) | - |
| BenchmarkTest01474 | sqli | yes | UNK (4, 31) | java/lang/String/<init>:, java/lang/String/getBytes:, org/apache/commons/codec/binary/Base64/decodeBase64:, org/apache/commons/codec/binary/Base64/encodeBase64: |
| BenchmarkTest01558 | sqli | yes | VIOL (2, 14) | - |
| BenchmarkTest01631 | sqli | yes | VIOL (2, 12) | - |
| BenchmarkTest01728 | sqli | yes | UNK (2, 101) | java/net/URLDecoder/decode: |
| BenchmarkTest01730 | sqli | yes | UNK (2, 98) | java/net/URLDecoder/decode: |
| BenchmarkTest01887 | sqli | yes | VIOL (2, 13) | java/net/URLDecoder/decode: |
| BenchmarkTest02092 | sqli | yes | VIOL (2, 14) | java/net/URLDecoder/decode: |
| BenchmarkTest02177 | sqli | yes | VIOL (2, 12) | - |
| BenchmarkTest02281 | sqli | yes | VIOL (2, 15) | java/util/Map/get: |
| BenchmarkTest02453 | sqli | yes | UNK (1, 21) | java/lang/String/<init>:, java/lang/String/getBytes:, org/apache/commons/codec/binary/Base64/decodeBase64:, org/apache/commons/codec/binary/Base64/encodeBase64: |
| BenchmarkTest02635 | sqli | yes | UNK (2, 94) | java/net/URLDecoder/decode: |
| BenchmarkTest02644 | sqli | yes | UNK (2, 101) | java/net/URLDecoder/decode: |
| BenchmarkTest00330 | sqli | no | UNK (1, 19) | java/lang/String/<init>:, java/lang/String/getBytes:, java/net/URLDecoder/decode:, org/apache/commons/codec/binary/Base64/decodeBase64:, org/apache/commons/codec/binary/Base64/encodeBase64: |
| BenchmarkTest00589 | sqli | no | SAFE (4, 18) | - |
| BenchmarkTest00672 | sqli | no | SAFE (1, 9) | - |
| BenchmarkTest00675 | sqli | no | SAFE (1, 12) | - |
| BenchmarkTest00924 | sqli | no | SAFE (1, 9) | - |
| BenchmarkTest00931 | sqli | no | SAFE (1, 13) | - |
| BenchmarkTest00938 | sqli | no | SAFE (1, 26) | java/lang/String/<init>:, org/apache/commons/codec/binary/Base64/decodeBase64:, org/apache/commons/codec/binary/Base64/encodeBase64: |
| BenchmarkTest01216 | sqli | no | UNK (1, 10) | java/net/URLDecoder/decode: |
| BenchmarkTest01307 | sqli | no | SAFE (1, 9) | - |
| BenchmarkTest01385 | sqli | no | UNK (1, 12) | java/util/Map/get: |
| BenchmarkTest01461 | sqli | no | SAFE (4, 17) | - |
| BenchmarkTest01469 | sqli | no | UNK (4, 35) | java/lang/String/<init>:, java/lang/String/getBytes:, org/apache/commons/codec/binary/Base64/decodeBase64:, org/apache/commons/codec/binary/Base64/encodeBase64: |
| BenchmarkTest01732 | sqli | no | UNK (2, 100) | java/net/URLDecoder/decode: |
| BenchmarkTest01877 | sqli | no | UNK (1, 11) | java/net/URLDecoder/decode: |
| BenchmarkTest01885 | sqli | no | UNK (1, 11) | java/net/URLDecoder/decode: |
| BenchmarkTest01967 | sqli | no | UNK (1, 12) | java/net/URLDecoder/decode: |
| BenchmarkTest02176 | sqli | no | SAFE (1, 12) | - |
| BenchmarkTest02452 | sqli | no | UNK (1, 26) | java/lang/String/<init>:, java/lang/String/getBytes:, org/apache/commons/codec/binary/Base64/decodeBase64:, org/apache/commons/codec/binary/Base64/encodeBase64: |
| BenchmarkTest02539 | sqli | no | UNK (1, 22) | java/lang/String/<init>:, java/lang/String/getBytes:, org/apache/commons/codec/binary/Base64/decodeBase64:, org/apache/commons/codec/binary/Base64/encodeBase64: |
| BenchmarkTest02652 | sqli | no | UNK (2, 85) | java/lang/String/<init>:, java/lang/String/getBytes:, java/net/URLDecoder/decode:, org/apache/commons/codec/binary/Base64/decodeBase64:, org/apache/commons/codec/binary/Base64/encodeBase64: |
| BenchmarkTest02731 | sqli | no | SAFE (1, 11) | - |
| BenchmarkTest02732 | sqli | no | SAFE (1, 11) | - |
| BenchmarkTest02736 | sqli | no | SAFE (1, 11) | - |
| BenchmarkTest02737 | sqli | no | SAFE (1, 11) | - |
