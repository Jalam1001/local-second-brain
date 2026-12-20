# Update check

Chain: old1.apk -> new.apk; answer model qwen2.5-1.5b-instruct-q4_k_m.

| Check | Expected | Actual | Result |
|---|---|---|---|
| U01 First build 0.1.0 installs, downloads models and indexes | models installed, index done | API up=True, search models in 20 s, qwen2.5-1.5b-instruct-q4_k_m in 70 s, query 200 with 1 results | PASS |
| U02c After the update to 0.2.0, files of removed folders are gone from the index | no indexed file outside the listed folder | files 3; outside the listed folder [] | PASS |
| U02 Update to 0.2.0 keeps running with its models | installs as an update, one process for 6 minutes, no crash, models kept and not downloaded | install Success; API up=True; processes ['2813']; crash lines 0; ANR files []; answer model kept=True; downloads seen=0; last state {'t': 358, 'pid': '2813', 'api': 200, 'search': [False, 'found on phone', 'ocr/det.onnx on the phone is damaged; download the models again'], 'answer': [False, 'found on phone', 'done', 1117320736, None]} | PASS |
| U80 The model list opens downward and every model in it can be seen | all 8 models listed below the field, none above it | field found=True; seen 8 of 8; missing []; drawn above the field []; screenshots 2 | PASS |
| U90 After the update every tab opens and the answer model still answers | no crash, every tab opens, answer kind llm | tabs {'tab_setup': True, 'tab_compare': True, 'tab_folders': True, 'tab_ask': True}; query 200 kind=summary in 1 s; crash lines 0 | FAIL |
