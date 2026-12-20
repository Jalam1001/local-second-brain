# Update check

Chain: old1.apk -> new.apk; answer model qwen3.5-4b-q4_k_m.

| Check | Expected | Actual | Result |
|---|---|---|---|
| U01 First build 0.1.1 installs, downloads models and indexes | models installed, index done | API up=True, search models in 21 s, qwen3.5-4b-q4_k_m in 185 s, query 200 with 1 results | PASS |
| U02 Update to 0.2.0 keeps running with its models | installs as an update, one process for 6 minutes, no crash, models kept and not downloaded | install Success; API up=True; processes ['3219']; crash lines 0; ANR files []; answer model kept=True; downloads seen=0; last state {'t': 359, 'pid': '3219', 'api': 200, 'search': [False, None, None], 'answer': [False, None, None, 0, None]} | PASS |
| U80 The model list opens downward and every model in it can be seen | all 8 models listed below the field, none above it | field found=True; seen 8 of 8; missing []; drawn above the field []; screenshots 2 | PASS |
| U90 After the update every tab opens and the answer model still answers | no crash, every tab opens, answer kind llm | tabs {'tab_setup': True, 'tab_compare': True, 'tab_folders': True, 'tab_ask': True}; query 200 kind=llm in 183 s; crash lines 0 | PASS |
