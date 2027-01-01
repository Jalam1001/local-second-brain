# DT-OCR-1.0 check against PP-OCRv5 (Jan 1, 2027)

Run 53184726733 (ui-shots.yml, script dtocr_probe.py, commit c27dcbf), scored again with the LaTeX check of commit after it (\\rightarrow is read as \\to). Emulator = x86_64 Android emulator on a GitHub runner, 4 cores, 8 GB; "this machine" = the runner itself (Intel Xeon, 4 cores). No phone was used.

Emulator: {'abis': 'x86_64', 'cpus': '4', 'cpu': 'model name\t: Android virtual processor', 'ram': 'MemTotal:        8137024 kB'}
This machine: model name	: Intel(R) Xeon(R) 6973P-C
4
Weights: inclusionAI/DT-OCR-1.0 at 0ead0a95d2abedcd4de881472d21a8090984bef4, 1706030528 bytes; card licence apache-2.0; code licence: Apache License
Config: {"architectures": ["Qwen3_5ForConditionalGeneration"], "model_type": "qwen3_5", "dtype": "bfloat16", "text": {"num_hidden_layers": 24, "hidden_size": 1024, "vocab_size": 248320, "model_type": "qwen3_5_text", "layer_types": ["linear_attention", "linear_attention", "linear_attention", "full_attention", "linear_attention", "linear_attention", "linear_attention", "full_attention", "linear_attention", "linear_attention", "linear_attention", "full_attention", "linear_attention", "linear_attention", "linear_attention", "full_attention", "linear_attention", "linear_attention", "linear_attention", "full_attention", "linear_attention", "linear_attention", "linear_attention", "full_attention"]}, "vision": {"depth": 12, "hidden_size": 768, "patch_size": 16, "spatial_merge_size": 2, "model_type": "qwen3_5"}}
llama.cpp: {'tag': 'b13468', 'commit': '87a9305f08205364d0b1c3fcee77ef72f6477501'}
Conversion: {"text_f16": 0, "vision_f16": 0}
GGUF files: {"mmproj-f16.gguf": 204986560, "dtocr-q8_0.gguf": 811846624, "dtocr-q4_k_m.gguf": 534707168, "dtocr-f16.gguf": 1516742272}
Test program: {"x86_64": 75051464, "arm64-v8a": 76984048}
Layout model: tar 136847360 bytes, files {"inference.pdiparams": 135557882, "inference.json": 1277796, "inference.yml": 1482}, ONNX None bytes, loads None
Other DT-OCR repositories on Hugging Face: ['inclusionAI/DT-OCR-1.0', 'bartowski/DT-OCR-1.0-GGUF', 'calibress/DT-OCR-1.0-MLX-8bit', 'prithivMLmods/DT-OCR-1.0-GGUF', 'calibress/DT-OCR-1.0-MLX-4bit', 'calibress/DT-OCR-1.0-MLX-6bit', 'mlx-community/DT-OCR-1.0-OptiQ-4bit', 'mradermacher/DT-OCR-1.0-GGUF', 'IteraCompute/DT-OCR-1.0-NVFP4', 'IteraCompute/DT-OCR-1.0-MXFP4', 'ggufvault/DT-OCR-1.0-GGUF', 'ggufvault/DT-OCR-1.0-i1-GGUF', 'dtocre/llama-3-8b-Instruct-bnb-4bit-cgr', 'dtocre/llama-3.1-8b-Instruct-bnb-4bit-CGR-def2', 'dtocre/llama-3.1-8b-Instruct-bnb-4bit-CGR-def1', 'dtocre/llama-3.3-70b-Instruct-bnb-4bit-CGR-def1', 'dtocre/llama-3.3-70b-Instruct-bnb-4bit-CGR-def2', 'dtk9725/ocr_kaibo', 'flyeagle111/DT-OCR-1.0', '1bit-MONSTER/DT-OCR-1.0-loom']

## Scores (cer = character error rate, lower is better)
### dtocr_host_q8_0
{
 "text": {
  "parts": 7,
  "ms_each": 3655,
  "cer": 0.0
 },
 "photo": {
  "parts": 4,
  "ms_each": 4656,
  "cer": 0.0
 },
 "lowres": {
  "parts": 4,
  "ms_each": 2303,
  "cer": 0.0
 },
 "table": {
  "parts": 3,
  "ms_each": 8975,
  "cells_found": 1.0,
  "cells_in_place": 1.0
 },
 "formula": {
  "parts": 6,
  "ms_each": 2260,
  "exact": 6,
  "cer": 0.0
 }
}
process: {"summary": true, "load_ms": 516, "threads": 4, "ctx": 8192, "vm_hwm_kb": 2232108}
### dtocr_host_q4_k_m
{
 "text": {
  "parts": 7,
  "ms_each": 3528,
  "cer": 0.0
 },
 "photo": {
  "parts": 4,
  "ms_each": 4474,
  "cer": 0.0
 },
 "lowres": {
  "parts": 4,
  "ms_each": 2467,
  "cer": 0.0
 },
 "table": {
  "parts": 3,
  "ms_each": 9094,
  "cells_found": 1.0,
  "cells_in_place": 1.0
 },
 "formula": {
  "parts": 6,
  "ms_each": 2327,
  "exact": 6,
  "cer": 0.0
 }
}
process: {"summary": true, "load_ms": 479, "threads": 4, "ctx": 8192, "vm_hwm_kb": 1604756}
### dtocr_host_f16
{
 "text": {
  "parts": 7,
  "ms_each": 5776,
  "cer": 0.0
 },
 "photo": {
  "parts": 4,
  "ms_each": 7028,
  "cer": 0.0
 },
 "lowres": {
  "parts": 4,
  "ms_each": 4301,
  "cer": 0.0
 },
 "table": {
  "parts": 3,
  "ms_each": 14041,
  "cells_found": 1.0,
  "cells_in_place": 1.0
 },
 "formula": {
  "parts": 6,
  "ms_each": 4261,
  "exact": 6,
  "cer": 0.0
 }
}
process: {"summary": true, "load_ms": 1063, "threads": 4, "ctx": 8192, "vm_hwm_kb": 3516976}
### dtocr_emu_q8_0
{
 "text": {
  "parts": 7,
  "ms_each": 16181,
  "cer": 0.0
 },
 "photo": {
  "parts": 4,
  "ms_each": 22136,
  "cer": 0.0
 },
 "lowres": {
  "parts": 4,
  "ms_each": 7783,
  "cer": 0.0
 },
 "table": {
  "parts": 3,
  "ms_each": 37374,
  "cells_found": 1.0,
  "cells_in_place": 1.0
 },
 "formula": {
  "parts": 6,
  "ms_each": 7735,
  "exact": 6,
  "cer": 0.0
 }
}
process: {"summary": true, "load_ms": 907, "threads": 4, "ctx": 8192, "vm_hwm_kb": 1332408}
### dtocr_emu_q4_k_m
{
 "text": {
  "parts": 7,
  "ms_each": 22953,
  "cer": 0.0
 },
 "photo": {
  "parts": 4,
  "ms_each": 30399,
  "cer": 0.0
 },
 "lowres": {
  "parts": 4,
  "ms_each": 10958,
  "cer": 0.0
 },
 "table": {
  "parts": 3,
  "ms_each": 50962,
  "cells_found": 1.0,
  "cells_in_place": 1.0
 },
 "formula": {
  "parts": 6,
  "ms_each": 10982,
  "exact": 6,
  "cer": 0.0
 }
}
process: {"summary": true, "load_ms": 549, "threads": 4, "ctx": 8192, "vm_hwm_kb": 1061864}
### ppocr_emu
{
 "text": {
  "parts": 7,
  "ms_each": 359,
  "cer": 0.0
 },
 "photo": {
  "parts": 4,
  "ms_each": 370,
  "cer": 0.0009
 },
 "lowres": {
  "parts": 4,
  "ms_each": 294,
  "cer": 0.0
 },
 "table": {
  "parts": 3,
  "ms_each": 339,
  "cells_found": 0.974
 },
 "formula": {
  "parts": 6,
  "ms_each": 116
 }
}
process: null
### whole pages
{
 "ppocr_emu_page_text": {
  "cer": 0.0012,
  "ms": 1532
 },
 "ppocr_emu_page_photo": {
  "cer": 0.0012,
  "ms": 1528
 },
 "ppocr_emu_page_lowres": {
  "cer": 0.0012,
  "ms": 1365
 },
 "dtocr_host_page_text": {
  "cer": 0.0,
  "ms": 45473,
  "image_tokens": 2052
 },
 "dtocr_host_page_mixed": {
  "ms": 45842,
  "image_tokens": 2052,
  "words": 132,
  "start": "Club report for March\n\nIn March the heater failed twice. The repair cost 245.80 dollars, and the club agreed to replace the old thermostat with a digital one that sends a warning when the air drops below 8 degrees Celsius. The new unit was fitted on 15 March and has worked without trouble since then.\n\n| Cost                  | Amount | Paid |\n|-----------------------|--------|------|\n| Heater repa"
 },
 "dtocr_emu_page_mixed": {
  "ms": 208989,
  "image_tokens": 2052,
  "words": 132,
  "start": "Club report for March\n\nIn March the heater failed twice. The repair cost 245.80 dollars, and the club agreed to replace the old thermostat with a digital one that sends a warning when the air drops below 8 degrees Celsius. The new unit was fitted on 15 March and has worked without trouble since then.\n\n| Cost                  | Amount | Paid |\n|-----------------------|--------|------|\n| Heater repa"
 }
}
### layout model against the real parts
{
 "page_formula": {
  "parts": 5,
  "found_right_kind": 5,
  "seconds": 2.24,
  "boxes": 6
 },
 "page_lowres": {
  "parts": 4,
  "found_right_kind": 3,
  "seconds": 1.66,
  "boxes": 4
 },
 "page_mixed": {
  "parts": 5,
  "found_right_kind": 5,
  "seconds": 1.63,
  "boxes": 5
 },
 "page_photo": {
  "parts": 4,
  "found_right_kind": 3,
  "seconds": 1.83,
  "boxes": 4
 },
 "page_table": {
  "parts": 2,
  "found_right_kind": 2,
  "seconds": 1.82,
  "boxes": 4
 },
 "page_text": {
  "parts": 4,
  "found_right_kind": 4,
  "seconds": 1.68,
  "boxes": 4
 }
}
### layout then DT-OCR, this machine, Q8_0
{
 "page_mixed": {
  "parts": [
   {
    "id": "page_mixed_1_text",
    "found": true,
    "read_as": "text",
    "cer": 0.0,
    "ms": 711
   },
   {
    "id": "page_mixed_2_text",
    "found": true,
    "read_as": "text",
    "cer": 0.0,
    "ms": 4522
   },
   {
    "id": "page_mixed_3_table",
    "found": true,
    "read_as": "table",
    "cells_found": 1.0,
    "cells_in_place": 1.0,
    "grid": [
     4,
     3
    ],
    "truth_grid": [
     4,
     3
    ],
    "ms": 5330
   },
   {
    "id": "page_mixed_4_formula",
    "found": true,
    "read_as": "formula",
    "exact": true,
    "cer": 0.0,
    "ms": 1643
   },
   {
    "id": "page_mixed_5_text",
    "found": true,
    "read_as": "text",
    "cer": 0.0,
    "ms": 3347
   }
  ],
  "ms_all": 15553,
  "boxes_read": 5
 },
 "page_photo": {
  "parts": [
   {
    "id": "page_photo_1_text",
    "found": true,
    "read_as": "text",
    "cer": 0.0,
    "ms": 492
   },
   {
    "id": "page_photo_2_text",
    "found": true,
    "read_as": "text",
    "cer": 0.0,
    "ms": 5228
   },
   {
    "id": "page_photo_3_text",
    "found": true,
    "read_as": "text",
    "cer": 0.0,
    "ms": 5063
   },
   {
    "id": "page_photo_4_text",
    "found": true,
    "read_as": "text",
    "cer": 0.0,
    "ms": 3838
   }
  ],
  "ms_all": 14621,
  "boxes_read": 4
 },
 "page_formula": {
  "parts": [
   {
    "id": "page_formula_1_formula",
    "found": true,
    "read_as": "formula",
    "exact": true,
    "cer": 0.0,
    "ms": 2150
   },
   {
    "id": "page_formula_2_formula",
    "found": true,
    "read_as": "formula",
    "exact": true,
    "cer": 0.0,
    "ms": 2109
   },
   {
    "id": "page_formula_3_formula",
    "found": true,
    "read_as": "formula",
    "exact": true,
    "cer": 0.0,
    "ms": 1895
   },
   {
    "id": "page_formula_4_formula",
    "found": true,
    "read_as": "formula",
    "exact": true,
    "cer": 0.0,
    "ms": 1867
   },
   {
    "id": "page_formula_5_formula",
    "found": true,
    "read_as": "formula",
    "exact": true,
    "cer": 0.0,
    "ms": 2641
   }
  ],
  "ms_all": 11067,
  "boxes_read": 6
 },
 "page_lowres": {
  "parts": [
   {
    "id": "page_lowres_1_text",
    "found": true,
    "read_as": "text",
    "cer": 0.0,
    "ms": 463
   },
   {
    "id": "page_lowres_2_text",
    "found": true,
    "read_as": "text",
    "cer": 0.0,
    "ms": 3257
   },
   {
    "id": "page_lowres_3_text",
    "found": true,
    "read_as": "text",
    "cer": 0.0,
    "ms": 3042
   },
   {
    "id": "page_lowres_4_text",
    "found": true,
    "read_as": "text",
    "cer": 0.0,
    "ms": 2298
   }
  ],
  "ms_all": 9060,
  "boxes_read": 4
 },
 "page_table": {
  "parts": [
   {
    "id": "page_table_1_table",
    "found": true,
    "read_as": "table",
    "cells_found": 1.0,
    "cells_in_place": 1.0,
    "grid": [
     7,
     4
    ],
    "truth_grid": [
     7,
     4
    ],
    "ms": 13792
   },
   {
    "id": "page_table_2_table",
    "found": true,
    "read_as": "table",
    "cells_found": 1.0,
    "cells_in_place": 1.0,
    "grid": [
     5,
     3
    ],
    "truth_grid": [
     5,
     3
    ],
    "ms": 6520
   }
  ],
  "ms_all": 21638,
  "boxes_read": 4
 }
}

## What each wrote (emulator Q8_0 and PP-OCRv5)
- page_text_1_text truth: "Greenhouse Notes"
  dtocr: "Greenhouse Notes"
  ppocr: "Greenhouse Notes"
- page_text_2_text truth: "The small greenhouse behind the library was built in 1987 from recycled window frames. It holds about forty tomato plants in summer and a row of citrus trees that are moved inside before the first frost. Volunteers water the beds every morning at seven and write the soil temperature in a notebook k
  dtocr: "The small greenhouse behind the library was built in 1987 from recycled window frames. It holds about forty tomato plants in summer and a row of citrus trees that are moved inside before the first frost. Volunteers water the beds every morning at seven and write the soil temperature in a notebook kept by the door."
  ppocr: "The small greenhouse behind the library was built in 1987 from recycled window frames.\nIt holds about forty tomato plants in summer and a row of citrus trees that are moved\ninside before the first frost. Volunteers water the beds every morning at seven and write\nthe soil temperature in a notebook kept by the door."
- page_text_3_text truth: "In March the heater failed twice. The repair cost 245.80 dollars, and the club agreed to replace the old thermostat with a digital one that sends a warning when the air drops below 8 degrees Celsius. The new unit was fitted on 15 March and has worked without trouble since then."
  dtocr: "In March the heater failed twice. The repair cost 245.80 dollars, and the club agreed to replace the old thermostat with a digital one that sends a warning when the air drops below 8 degrees Celsius. The new unit was fitted on 15 March and has worked without trouble since then."
  ppocr: "In March the heater failed twice. The repair cost 245.80 dollars, and the club agreed to\nreplace the old thermostat with a digital one that sends a warning when the air drops\nbelow 8 degrees Celsius. The new unit was fitted on 15 March and has worked without\ntrouble since then."
- page_text_4_text truth: "Next year the club plans to add a rain barrel, a second bench for seedlings and a shade cloth for July. Anyone who wants to help can sign the sheet at the front desk or write to the garden committee."
  dtocr: "Next year the club plans to add a rain barrel, a second bench for seedlings and a shade cloth for July. Anyone who wants to help can sign the sheet at the front desk or write to the garden committee."
  ppocr: "Next year the club plans to add a rain barrel, a second bench for seedlings and a shade\ncloth for July. Anyone who wants to help can sign the sheet at the front desk or write to\nthe garden committee."
- page_photo_1_text truth: "Greenhouse Notes"
  dtocr: "Greenhouse Notes"
  ppocr: "Greenhouse Notes"
- page_photo_2_text truth: "The small greenhouse behind the library was built in 1987 from recycled window frames. It holds about forty tomato plants in summer and a row of citrus trees that are moved inside before the first frost. Volunteers water the beds every morning at seven and write the soil temperature in a notebook k
  dtocr: "The small greenhouse behind the library was built in 1987 from recycled window frames. It holds about forty tomato plants in summer and a row of citrus trees that are moved inside before the first frost. Volunteers water the beds every morning at seven and write the soil temperature in a notebook kept by the door."
  ppocr: "The small greenhouse behind the library was built in 1987 from recycled window frames.\nIt holds about forty tomato plants in summer and a row of citrus trees that are moved\ninside before the first frost. Volunteers water the beds every morning at seven and write\nthe soil temperature in a notebook kept by the door."
- page_photo_3_text truth: "In March the heater failed twice. The repair cost 245.80 dollars, and the club agreed to replace the old thermostat with a digital one that sends a warning when the air drops below 8 degrees Celsius. The new unit was fitted on 15 March and has worked without trouble since then."
  dtocr: "In March the heater failed twice. The repair cost 245.80 dollars, and the club agreed to replace the old thermostat with a digital one that sends a warning when the air drops below 8 degrees Celsius. The new unit was fitted on 15 March and has worked without trouble since then."
  ppocr: "In March the heater failed twice. The repair cost 245.80 dollars, and the club agreed to\nreplace the old thermostat with a digital one that sends a warning when the air drops\nbelow 8 degrees Celsius. The new unit was ftted on 15 March and has worked without\ntrouble since then."
- page_photo_4_text truth: "Next year the club plans to add a rain barrel, a second bench for seedlings and a shade cloth for July. Anyone who wants to help can sign the sheet at the front desk or write to the garden committee."
  dtocr: "Next year the club plans to add a rain barrel, a second bench for seedlings and a shade cloth for July. Anyone who wants to help can sign the sheet at the front desk or write to the garden committee."
  ppocr: "Next year the club plans to add a rain barrel, a second bench for seedlings and a shade\ncloth for July. Anyone who wants to help can sign the sheet at the front desk or write to\nthe garden committee."
- page_lowres_1_text truth: "Greenhouse Notes"
  dtocr: "Greenhouse Notes"
  ppocr: "Greenhouse Notes"
- page_lowres_2_text truth: "The small greenhouse behind the library was built in 1987 from recycled window frames. It holds about forty tomato plants in summer and a row of citrus trees that are moved inside before the first frost. Volunteers water the beds every morning at seven and write the soil temperature in a notebook k
  dtocr: "The small greenhouse behind the library was built in 1987 from recycled window frames. It holds about forty tomato plants in summer and a row of citrus trees that are moved inside before the first frost. Volunteers water the beds every morning at seven and write the soil temperature in a notebook kept by the door."
  ppocr: "The small greenhouse behind the library was built in 1987 from recycled window frames.\nIt holds about forty tomato plants in summer and a row of citrus trees that are moved\ninside before the first frost. Volunteers water the beds every morning at seven and write\nthe soil temperature in a notebook kept by the door."
- page_lowres_3_text truth: "In March the heater failed twice. The repair cost 245.80 dollars, and the club agreed to replace the old thermostat with a digital one that sends a warning when the air drops below 8 degrees Celsius. The new unit was fitted on 15 March and has worked without trouble since then."
  dtocr: "In March the heater failed twice. The repair cost 245.80 dollars, and the club agreed to replace the old thermostat with a digital one that sends a warning when the air drops below 8 degrees Celsius. The new unit was fitted on 15 March and has worked without trouble since then."
  ppocr: "In March the heater failed twice. The repair cost 245.80 dollars, and the club agreed to\nreplace the old thermostat with a digital one that sends a warning when the air drops\nbelow 8 degrees Celsius. The new unit was fitted on 15 March and has worked without\ntrouble since then."
- page_lowres_4_text truth: "Next year the club plans to add a rain barrel, a second bench for seedlings and a shade cloth for July. Anyone who wants to help can sign the sheet at the front desk or write to the garden committee."
  dtocr: "Next year the club plans to add a rain barrel, a second bench for seedlings and a shade cloth for July. Anyone who wants to help can sign the sheet at the front desk or write to the garden committee."
  ppocr: "Next year the club plans to add a rain barrel, a second bench for seedlings and a shade\ncloth for July. Anyone who wants to help can sign the sheet at the front desk or write to\nthe garden committee."
- page_table_1_table truth: [["Item", "Qty", "Unit price", "Total"], ["Heater repair", "1", "245.80", "245.80"], ["Digital thermostat", "1", "89.99", "89.99"], ["Tomato seedlings", "40", "1.25", "50.00"], ["Shade cloth, 3 m", "2", "18.40", "36.80"], ["Rain barrel", "1", "64.00", "64.00"], ["Total due", "", "", "486.59"]]
  dtocr: "<fcel>Item<fcel>Qty<fcel>Unit price<fcel>Total<nl><fcel>Heater repair<fcel>1<fcel>245.80<fcel>245.80<nl><fcel>Digital thermostat<fcel>1<fcel>89.99<fcel>89.99<nl><fcel>Tomato seedlings<fcel>40<fcel>1.25<fcel>50.00<nl><fcel>Shade cloth, 3 m<fcel>2<fcel>18.40<fcel>36.80<nl><fcel>Rain barrel<fcel>1<fcel>64.00<fcel>64.00<nl><fcel>Total due<ecel><ecel><fcel>486.59<nl>"
  ppocr: "Item Qty Unit price Total\nHeater repair 1 245.80 245.80\nDigital thermostat 89.99 89.99\nTomato seedlings 1.25 50.00\nShade cloth, 3 m 2 18.40 36.80\nRain barrel 1 64.00 64.00\nTotal due 486.59"
- page_table_2_table truth: [["Day", "Time", "Volunteer"], ["Monday", "7:00", "Rosa"], ["Wednesday", "7:30", "Imran"], ["Friday", "7:00", "Dana"], ["Sunday", "9:15", "Lee"]]
  dtocr: "<fcel>Day<fcel>Time<fcel>Volunteer<nl><fcel>Monday<fcel>7:00<fcel>Rosa<nl><fcel>Wednesday<fcel>7:30<fcel>Imran<nl><fcel>Friday<fcel>7:00<fcel>Dana<nl><fcel>Sunday<fcel>9:15<fcel>Lee<nl>"
  ppocr: "Day Time Volunteer\nMonday 7:00 Rosa\nWednesday 7:30 Imran\nFriday 7:00 Dana\nSunday 9:15 Lee"
- page_formula_1_formula truth: "x = \\frac{-b \\pm \\sqrt{b^2 - 4ac}}{2a}"
  dtocr: "\\[x = { \\frac { - b \\pm { \\sqrt { \\, b ^ { 2 } - 4 a c \\, } } } { 2 a } }\\]"
  ppocr: "\u2212b \u00b1 \u221a b2 \u2212 4ac\nx =\n2a"
- page_formula_2_formula truth: "\\int_{-\\infty}^{\\infty} e^{-x^2}\\,dx = \\sqrt{\\pi}"
  dtocr: "\\[\\int _ { - \\infty } ^ { \\infty } e ^ { - x ^ { 2 } } \\, d x = { \\sqrt { \\pi } }\\]"
  ppocr: "00\n22 dx = \u221a\u03c0\n18"
- page_formula_3_formula truth: "\\sum_{n=1}^{\\infty} \\frac{1}{n^2} = \\frac{\\pi^2}{6}"
  dtocr: "\\[\\sum _ { n = 1 } ^ { \\infty } { \\frac { 1 } { n ^ { 2 } } } = { \\frac { \\pi ^ { 2 } } { 6 } }\\]"
  ppocr: "\u25a18 8 1 72\nn=1n 2 9"
- page_formula_4_formula truth: "P(A \\mid B) = \\frac{P(B \\mid A)\\,P(A)}{P(B)}"
  dtocr: "\\[P (A \\mid B) = \\frac {P (B \\mid A) P (A)}{P (B)}\\]"
  ppocr: "P(A | B) = P(B | A) P(A)\nP(B)"
- page_formula_5_formula truth: "f'(x) = \\lim_{h \\to 0} \\frac{f(x+h) - f(x)}{h}"
  dtocr: "\\[f ^ { \\prime } ( x ) = \\operatorname* { l i m } _ { h \\to 0 } { \\frac { f ( x + h ) - f ( x ) } { h } }\\]"
  ppocr: "f(x + h) \u2212 f(x)\nf \u2032(x) = lim\nh\u21920 h"
- page_mixed_1_text truth: "Club report for March"
  dtocr: "Club report for March"
  ppocr: "Club report for March"
- page_mixed_2_text truth: "In March the heater failed twice. The repair cost 245.80 dollars, and the club agreed to replace the old thermostat with a digital one that sends a warning when the air drops below 8 degrees Celsius. The new unit was fitted on 15 March and has worked without trouble since then."
  dtocr: "In March the heater failed twice. The repair cost 245.80 dollars, and the club agreed to replace the old thermostat with a digital one that sends a warning when the air drops below 8 degrees Celsius. The new unit was fitted on 15 March and has worked without trouble since then."
  ppocr: "In March the heater failed twice. The repair cost 245.80 dollars, and the club agreed to\nreplace the old thermostat with a digital one that sends a warning when the air drops\nbelow 8 degrees Celsius. The new unit was fitted on 15 March and has worked without\ntrouble since then."
- page_mixed_3_table truth: [["Cost", "Amount", "Paid"], ["Heater repair", "245.80", "Yes"], ["Thermostat", "89.99", "Yes"], ["Seedlings", "50.00", "No"]]
  dtocr: "<fcel>Cost<fcel>Amount<fcel>Paid<nl><fcel>Heater repair<fcel>245.80<fcel>Yes<nl><fcel>Thermostat<fcel>89.99<fcel>Yes<nl><fcel>Seedlings<fcel>50.00<fcel>No<nl>"
  ppocr: "Cost Amount Paid\nHeater repair 245.80 Yes\nThermostat 89.99 Yes\nSeedlings 50.00 NO"
- page_mixed_4_formula truth: "\\bar{t} = \\frac{1}{n}\\sum_{i=1}^{n} t_i"
  dtocr: "\\[\\bar { t } { = } \\frac { 1 } { n } { \\sum _ { i = 1 } ^ { n } } t _ { i }\\]"
  ppocr: "n\n1\n=1"
- page_mixed_5_text truth: "Next year the club plans to add a rain barrel, a second bench for seedlings and a shade cloth for July. Anyone who wants to help can sign the sheet at the front desk or write to the garden committee."
  dtocr: "Next year the club plans to add a rain barrel, a second bench for seedlings and a shade cloth for July. Anyone who wants to help can sign the sheet at the front desk or write to the garden committee."
  ppocr: "Next year the club plans to add a rain barrel, a second bench for seedlings and a shade\ncloth for July. Anyone who wants to help can sign the sheet at the front desk or write to\nthe garden committee."

## Errors
