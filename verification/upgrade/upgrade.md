# Update check

Chain: old1.apk -> old2.apk -> new.apk; answer model qwen3.5-4b-q4_k_m.

| Check | Expected | Actual | Result |
|---|---|---|---|
| U01 First build 0.1.1 installs, downloads models and indexes | models installed, index done | API up=True, search models in 20 s, qwen3.5-4b-q4_k_m in 246 s, query 200 with 1 results | PASS |
| U02 Update to 0.1.1 keeps running with its models | installs as an update, one process for 6 minutes, no crash, models kept and not downloaded | install Success; API up=True; processes ['3181']; crash lines 0; ANR files []; answer model kept=True; downloads seen=0; last state {'t': 62, 'pid': '3181', 'api': 200, 'search': [False, 'found on phone', None], 'answer': [False, 'found on phone', 'done', 3413361504, None]} | PASS |
| U03 Update to 0.1.1 keeps running with its models | installs as an update, one process for 6 minutes, no crash, models kept and not downloaded | install Performing Streamed Install; API up=True; processes ['3181']; crash lines 0; ANR files []; answer model kept=True; downloads seen=0; last state {'t': 61, 'pid': '3181', 'api': 200, 'search': [False, 'found on phone', None], 'answer': [False, 'found on phone', 'done', 3413361504, None]} | FAIL |
| U90 After the update every tab opens, the model list opens, and the answer model still answers | no crash, tabs and drop-down open, answer kind llm | tabs {'tab_setup': True, 'tab_compare': False, 'tab_folders': True, 'tab_ask': True}; model list open=False; query 200 kind=llm in 246 s; crash lines 0 | FAIL |
