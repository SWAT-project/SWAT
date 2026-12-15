| case | order | limit (s) | mode | verdict | expected | requests | solver calls | first violation (s) | wall (s) | SA (s) | desyncs |
|---|---|---|---|---|---|---|---|---|---|---|---|
| opta-generator | coverage | 180 | nosa | UNKNOWN | VIOLATION | 9 | 459 |  | 181.47 |  | 0 |
| opta-generator | coverage | 180 | sa | VIOLATION | VIOLATION | 11 | 33 | 33.8 | 33.8 | 3.9 | 0 |
| opta-nobug | coverage | 180 | nosa | UNKNOWN | SAFE | 9 | 467 |  | 182.43 |  | 0 |
| opta-nobug | coverage | 180 | sa | SAFE | SAFE | 1 | 0 |  | 4.11 | 3.8 | 0 |
| pfe-csv-quote | dfs | 180 | nosa | VIOLATION | VIOLATION | 7 | 9 | 1.49 | 1.49 |  | 0 |
| pfe-csv-quote | dfs | 180 | sa | VIOLATION | VIOLATION | 6 | 8 | 5.96 | 5.96 | 4.4 | 0 |
| pfe-import-nobug | coverage | 180 | nosa | UNKNOWN | SAFE | 398 | 1291 |  | 180.0 |  | 0 |
| pfe-import-nobug | coverage | 180 | sa | UNKNOWN | SAFE | 1 | 0 |  | 4.28 | 3.8 | 0 |
| t1-d5 | coverage | 180 | nosa | VIOLATION | VIOLATION | 8 | 7 | 0.89 | 0.89 |  | 0 |
| t1-d5 | coverage | 180 | sa | VIOLATION | VIOLATION | 7 | 6 | 4.58 | 4.58 | 3.8 | 0 |
| t1-d5 | dfs | 180 | nosa | VIOLATION | VIOLATION | 8 | 7 | 0.79 | 0.79 |  | 0 |
| t1-d5 | dfs | 180 | sa | VIOLATION | VIOLATION | 7 | 6 | 5.28 | 5.28 | 4.5 | 0 |
