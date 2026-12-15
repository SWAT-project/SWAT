| config | n | TP | FN (of which UNKNOWN) | TN (of which UNKNOWN) | FP | TPR | FPR | score | SAFE proven |
|---|---|---|---|---|---|---|---|---|---|
| raw-sa | 34 | 13 | 4 (4) | 17 (6) | 0 | 0.76 | 0.00 | 0.76 | 11 |
| raw-nosa | 34 | 13 | 4 (4) | 17 (6) | 0 | 0.76 | 0.00 | 0.76 | 11 |
| models-sa | 34 | 13 | 4 (4) | 17 (6) | 0 | 0.76 | 0.00 | 0.76 | 11 |
| models-nosa | 34 | 13 | 4 (4) | 17 (6) | 0 | 0.76 | 0.00 | 0.76 | 11 |
| raw-sa-unpatched | 34 | 9 | 8 (8) | 17 (6) | 0 | 0.53 | 0.00 | 0.53 | 11 |

| test | cat | real | raw-sa verdict (rounds, s) | raw-nosa verdict (rounds, s) | models-sa verdict (rounds, s) | models-nosa verdict (rounds, s) | raw-sa-unpatched verdict (rounds, s) | context loss (first run) |
|---|---|---|---|---|---|---|---|---|
| BenchmarkTest00159 | cmdi | yes | VIOL (2, 12) | VIOL (2, 3) | VIOL (9, 20) | VIOL (9, 11) | VIOL (2, 10) | java/net/URLDecoder/decode: |
| BenchmarkTest00176 | cmdi | yes | VIOL (2, 12) | VIOL (2, 3) | VIOL (9, 19) | VIOL (9, 11) | VIOL (2, 7) | java/net/URLDecoder/decode: |
| BenchmarkTest00496 | cmdi | yes | UNK (1, 25) | UNK (1, 2) | UNK (1, 23) | UNK (1, 3) | UNK (1, 20) | java/lang/String/<init>:, java/lang/String/getBytes:, java/util/Map/get:, org/apache/commons/codec/binary/Base64/decodeBase64:, org/apache/commons/codec/binary/Base64/encodeBase64: |
| BenchmarkTest00740 | cmdi | yes | VIOL (2, 20) | VIOL (2, 3) | VIOL (2, 13) | VIOL (2, 5) | VIOL (2, 15) | - |
| BenchmarkTest00823 | cmdi | yes | UNK (2, 271) | UNK (1, 278) | UNK (2, 266) | UNK (2, 277) | UNK (2, 267) | java/net/URLDecoder/decode: |
| BenchmarkTest00051 | cmdi | no | SAFE (1, 16) | SAFE (1, 2) | SAFE (1, 11) | SAFE (1, 3) | SAFE (1, 14) | - |
| BenchmarkTest00090 | cmdi | no | UNK (1, 19) | UNK (1, 2) | UNK (260, 178) | UNK (271, 188) | UNK (1, 14) | java/net/URLDecoder/decode: |
| BenchmarkTest00412 | cmdi | no | SAFE (1, 19) | SAFE (1, 2) | SAFE (1, 11) | SAFE (1, 3) | SAFE (1, 13) | - |
| BenchmarkTest00743 | cmdi | no | SAFE (1, 11) | SAFE (1, 2) | SAFE (1, 11) | SAFE (1, 2) | SAFE (1, 7) | - |
| BenchmarkTest01290 | cmdi | no | SAFE (1, 16) | SAFE (1, 2) | SAFE (1, 12) | SAFE (1, 3) | SAFE (1, 14) | - |
| BenchmarkTest02156 | cmdi | no | SAFE (1, 11) | SAFE (1, 2) | SAFE (1, 7) | SAFE (1, 2) | SAFE (1, 7) | - |
| BenchmarkTest00062 | pathtraver | yes | VIOL (2, 19) | VIOL (2, 3) | VIOL (9, 33) | VIOL (9, 14) | VIOL (2, 18) | java/io/FileInputStream/read:, java/lang/String/<init>:, java/net/URLDecoder/decode: |
| BenchmarkTest00215 | pathtraver | yes | VIOL (3, 20) | VIOL (3, 4) | VIOL (3, 21) | VIOL (3, 5) | VIOL (3, 20) | java/util/Set/contains: |
| BenchmarkTest02105 | pathtraver | yes | VIOL (2, 19) | VIOL (2, 3) | VIOL (2, 20) | VIOL (2, 3) | VIOL (2, 19) | - |
| BenchmarkTest02199 | pathtraver | yes | VIOL (2, 18) | VIOL (2, 3) | VIOL (2, 18) | VIOL (2, 3) | VIOL (2, 18) | java/util/Map/get: |
| BenchmarkTest00699 | pathtraver | no | SAFE (1, 17) | SAFE (1, 2) | SAFE (1, 18) | SAFE (1, 2) | SAFE (1, 17) | - |
| BenchmarkTest02029 | pathtraver | no | UNK (1, 18) | UNK (1, 2) | UNK (268, 196) | UNK (303, 183) | UNK (1, 17) | java/net/URLDecoder/decode: |
| BenchmarkTest02107 | pathtraver | no | SAFE (1, 16) | SAFE (1, 2) | SAFE (1, 18) | SAFE (1, 2) | SAFE (1, 17) | - |
| BenchmarkTest02200 | pathtraver | no | UNK (1, 17) | UNK (1, 2) | UNK (1, 17) | UNK (1, 2) | UNK (1, 17) | java/util/Map/get: |
| BenchmarkTest00112 | sqli | yes | VIOL (2, 19) | VIOL (2, 3) | VIOL (9, 32) | VIOL (9, 12) | VIOL (2, 18) | java/net/URLDecoder/decode: |
| BenchmarkTest00193 | sqli | yes | VIOL (2, 19) | VIOL (2, 3) | VIOL (9, 40) | VIOL (9, 27) | UNK (1, 14) | java/net/URLDecoder/decode: |
| BenchmarkTest00518 | sqli | yes | VIOL (2, 19) | VIOL (2, 3) | VIOL (2, 18) | VIOL (2, 3) | VIOL (2, 18) | java/util/Map/get: |
| BenchmarkTest00603 | sqli | yes | VIOL (5, 31) | VIOL (5, 7) | VIOL (5, 28) | VIOL (5, 9) | UNK (4, 26) | - |
| BenchmarkTest00767 | sqli | yes | VIOL (2, 18) | VIOL (2, 3) | VIOL (2, 20) | VIOL (2, 3) | UNK (1, 17) | - |
| BenchmarkTest00839 | sqli | yes | UNK (2, 271) | UNK (1, 279) | UNK (2, 269) | UNK (1, 276) | UNK (1, 14) | java/net/URLDecoder/decode: |
| BenchmarkTest01972 | sqli | yes | VIOL (2, 18) | VIOL (2, 3) | VIOL (9, 48) | VIOL (9, 18) | UNK (1, 17) | java/net/URLDecoder/decode: |
| BenchmarkTest02096 | sqli | yes | UNK (1, 33) | UNK (1, 2) | UNK (242, 189) | UNK (307, 181) | UNK (1, 32) | java/lang/String/<init>:, java/lang/String/getBytes:, java/net/URLDecoder/decode:, org/apache/commons/codec/binary/Base64/decodeBase64:, org/apache/commons/codec/binary/Base64/encodeBase64: |
| BenchmarkTest00202 | sqli | no | UNK (1, 38) | UNK (1, 2) | UNK (220, 192) | UNK (277, 185) | UNK (1, 32) | java/lang/String/<init>:, java/lang/String/getBytes:, java/net/URLDecoder/decode:, org/apache/commons/codec/binary/Base64/decodeBase64:, org/apache/commons/codec/binary/Base64/encodeBase64: |
| BenchmarkTest00436 | sqli | no | SAFE (1, 15) | SAFE (1, 2) | SAFE (1, 11) | SAFE (1, 3) | SAFE (1, 14) | - |
| BenchmarkTest00440 | sqli | no | SAFE (1, 14) | SAFE (1, 2) | SAFE (1, 12) | SAFE (1, 3) | SAFE (1, 14) | - |
| BenchmarkTest00763 | sqli | no | SAFE (1, 17) | SAFE (1, 2) | SAFE (1, 12) | SAFE (1, 3) | SAFE (1, 14) | - |
| BenchmarkTest00773 | sqli | no | SAFE (1, 15) | SAFE (1, 2) | SAFE (1, 12) | SAFE (1, 3) | SAFE (1, 15) | - |
| BenchmarkTest01092 | sqli | no | UNK (1, 16) | UNK (1, 2) | UNK (283, 199) | UNK (317, 182) | UNK (1, 17) | java/net/URLDecoder/decode: |
| BenchmarkTest01961 | sqli | no | UNK (1, 33) | UNK (1, 2) | UNK (217, 190) | UNK (274, 184) | UNK (1, 31) | java/lang/String/<init>:, java/lang/String/getBytes:, java/net/URLDecoder/decode:, org/apache/commons/codec/binary/Base64/decodeBase64:, org/apache/commons/codec/binary/Base64/encodeBase64: |
