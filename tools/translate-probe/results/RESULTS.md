# Translation model comparison (v0.3.0)

Run in GitHub Actions on a 4-core x86 machine with the app's own native core (tools/vlm-probe, llama.cpp as pinned in the app), greedy decoding, 4 threads. Speed and memory are figures for that machine, not for a phone.

Test sentences: 10 sentences from NTREX-128 (news, CC BY-SA 4.0, Microsoft) in each direction, English to each language and back, scored with chrF++ (sacrebleu; 0 to 100, higher is closer to the human translation), plus one check sentence of our own ("The meeting is on Friday at three in the afternoon.") that must name Friday in the target language.

| | hy-mt2-1.8b | qwen3.5-4b | translategemma-4b | qwen2.5-1.5b |
|---|---|---|---|---|
| Loads and translates | yes | yes | yes | yes |
| Replies | 210 of 210 | 210 of 210 | 210 of 210 | 210 of 210 |
| chrF++ English to others | 44.5 | 43.4 | 42.6 | 31.8 |
| chrF++ others to English | 53.4 | 57.1 | 52.8 | 46.9 |
| Check sentence names Friday | 10 of 10 | 10 of 10 | 10 of 10 | 4 of 10 |
| Tokens per second (CI CPU) | 27.6 | 12.9 | 7.9 | 30.6 |
| Peak memory MB (CI) | 2110 | 4223 | 5405 | 1853 |
| File GB | 1.13 | 2.74 | 2.49 | 1.12 |

chrF++ by direction:

| direction | hy-mt2-1.8b | qwen3.5-4b | translategemma-4b | qwen2.5-1.5b |
|---|---|---|---|---|
| en-es | 62.0 | 63.0 | 57.9 | 50.4 |
| es-en | 58.1 | 62.0 | 55.7 | 56.2 |
| en-zh | 21.0 | 18.4 | 18.3 | 18.0 |
| zh-en | 46.3 | 50.1 | 47.7 | 45.3 |
| en-hi | 44.8 | 41.7 | 44.2 | 16.2 |
| hi-en | 52.6 | 53.8 | 48.1 | 32.8 |
| en-ar | 44.4 | 45.0 | 45.5 | 29.2 |
| ar-en | 49.1 | 58.6 | 51.0 | 47.3 |
| en-fr | 55.4 | 58.1 | 52.8 | 46.4 |
| fr-en | 56.6 | 60.5 | 54.9 | 53.3 |
| en-pt | 54.4 | 58.3 | 54.3 | 47.6 |
| pt-en | 61.1 | 61.4 | 58.5 | 51.3 |
| en-ru | 46.6 | 50.1 | 46.8 | 36.7 |
| ru-en | 48.9 | 55.3 | 50.9 | 42.7 |
| en-ja | 33.8 | 24.4 | 28.5 | 15.7 |
| ja-en | 47.6 | 51.8 | 50.4 | 39.1 |
| en-de | 54.5 | 54.0 | 54.9 | 40.3 |
| de-en | 58.4 | 60.9 | 62.1 | 52.2 |
| en-ko | 28.3 | 20.5 | 23.0 | 17.5 |
| ko-en | 55.6 | 57.0 | 48.4 | 48.8 |

Check sentence replies:

hy-mt2-1.8b:
- Spanish: La reunión es el viernes a las tres de la tarde. (names Friday)
- Chinese: 会议在周五下午三点举行。 (names Friday)
- Hindi: बैठक शुक्रवार को दोपहर तीन बजे होगी। (names Friday)
- Arabic: الاجتماع سيكون يوم الجمعة في الساعة الثالثة بعد الظهر. (names Friday)
- French: La réunion a lieu vendredi à trois heures de l'après-midi. (names Friday)
- Portuguese: A reunião será na sexta-feira, às três da tarde. (names Friday)
- Russian: Встреча состоится в пятницу в три часа дня. (names Friday)
- Japanese: 会議は金曜日の午後3時です。 (names Friday)
- German: Die Besprechung findet am Freitag um drei Uhr nachmittags statt. (names Friday)
- Korean: 회의는 금요일 오후 3시에 열립니다. (names Friday)

qwen3.5-4b:
- Spanish: La reunión es el viernes a las tres de la tarde. (names Friday)
- Chinese: 会议定于周五下午三点举行。 (names Friday)
- Hindi: मिलन शुक्रवार को दोपहर तीन बजे होगा। (names Friday)
- Arabic: التجمع يوم الجمعة في الثالثة بعد الظهر. (names Friday)
- French: La réunion est vendredi à trois heures de l'après-midi. (names Friday)
- Portuguese: A reunião é nesta sexta-feira às três da tarde. (names Friday)
- Russian: Встреча состоится в пятницу в три часа дня. (names Friday)
- Japanese: 会議は金曜日の午後 3 時です。 (names Friday)
- German: Das Treffen findet am Freitag um drei Uhr nachmittags statt. (names Friday)
- Korean: 회의는 금요일 오후 3 시에 있습니다. (names Friday)

translategemma-4b:
- Spanish: La reunión es el viernes a las tres de la tarde. (names Friday)
- Chinese: 会议将于周五下午三点举行。 (names Friday)
- Hindi: यह बैठक शुक्रवार को दोपहर 3 बजे होगी। (names Friday)
- Arabic: اجتماعنا يوم الجمعة في الساعة الثالثة بعد الظهر. (names Friday)
- French: La réunion aura lieu le vendredi à 15 heures. (names Friday)
- Portuguese: A reunião está marcada para sexta-feira, às três da tarde. (names Friday)
- Russian: Встреча состоится в пятницу, в 15:00. (names Friday)
- Japanese: 会議は金曜日の午後3時に開催されます。 (names Friday)
- German: Das Meeting findet am Freitag um 15:00 Uhr statt. (names Friday)
- Korean: 회의는 금요일 오후 3시에 진행됩니다. (names Friday)

qwen2.5-1.5b:
- Spanish: La reunión está programada para el viernes a las tres de la tarde. (names Friday)
- Chinese: 会议定于周五下午三点举行。 (names Friday)
- Hindi: परीक्षा फ्रांसीसी को पन्ने 15 चौंत तिथी सुधार देखेगी. (NO Friday)
- Arabic: التقديم يوم الخميس في الثالثة بعد الزوال. (NO Friday)
- French: La réunion se tient vendredi à trois heures après-midi. (names Friday)
- Portuguese: A reunião está marcada para às três da tarde no dia 15. (NO Friday)
- Russian: Завтра в 15:00 состоится встреча. (NO Friday)
- Japanese: 会議は木曜日午後3時です。 (NO Friday)
- German: Das Treffen findet am Freitag um 14:00 statt. (names Friday)
- Korean: 회의는 토요일 오전 3시에召开됩니다. (NO Friday)

