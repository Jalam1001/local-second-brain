# Update check

Chain: old1.apk -> new.apk; answer model qwen3.5-4b-q4_k_m.

| Check | Expected | Actual | Result |
|---|---|---|---|
| U01 First build 0.3.3 installs, downloads models and indexes | models installed, the 3 test files indexed | API up=True, search models in 21 s, qwen3.5-4b-q4_k_m in 199 s (download error None), files on the phone 1, indexed 3, query 200 with 0 results | PASS |
| U02c After the update to 0.3.3, files of removed folders are gone from the index | no indexed file outside the listed folder | files 3; outside the listed folder [] | PASS |
| U02 Update to 0.3.3 keeps running with its models | installs as an update, one process for 6 minutes, no crash, models kept and not downloaded | install Success; API up=True; processes ['3290']; crash lines 0; ANR files []; answer model kept=True; downloads seen=0; last state {'t': 356, 'pid': '3290', 'api': 200, 'search': [False, None, None], 'answer': [False, None, None, 0, None]} | PASS |
| U80 The model list opens downward and every model in it can be seen | the drop-down lists the 1 models on the phone below its field; Add a model lists all 14 suggested models and translators | field found=True; drop-down ['qwen3.5-4b-q4_k_m'] (phone ['qwen3.5-4b-q4_k_m']); drawn above the field []; Add a model seen 14 of 14; missing []; screenshots 2 | PASS |
| U90 After the update every tab opens and the answer model still answers | no crash, every tab opens, answer kind llm, no model reported damaged | tabs {'tab_setup': True, 'tab_compare': True, 'tab_folders': True, 'tab_chat': True, 'tab_ask': True}; query 200 kind=llm in 207 s; note None; search model error None; crash lines 0 | PASS |
