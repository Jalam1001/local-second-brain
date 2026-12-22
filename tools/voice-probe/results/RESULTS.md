# Voice probe

sherpa-onnx 2.0.4; Model name:                              AMD EPYC 9V74 80-Core Processor; 2 threads. A GitHub server's CPU, not a phone.

Each voice speaks the test sentence; Whisper small writes it back down; CER is the character error rate between the two (lower is clearer).

| Voice | Language | Audio s | Made in s | RTF | Whisper CER | Whisper heard |
|---|---|---|---|---|---|---|
| supertonic | en | 5.91 | 0.91 | 0.154 | 0.049 | The library opens at 9 tomorrow morning and the meeting is on the seco |
| supertonic | es | 5.73 | 0.88 | 0.154 | 0.069 | La biblioteca abre mañana a las 9 y la reunión es en el segundo piso. |
| supertonic | hi | 5.66 | 0.9 | 0.159 | 0.566 | पुस्तकाले कल सुबहनाव बजे कुलत |
| supertonic | ar | 6.3 | 0.9 | 0.142 | 0.033 | تفتح المكتبة غدا في التاسعة الصباحا والاجتماع في الطابق الثاني |
| supertonic | fr | 5.79 | 0.91 | 0.157 | 0.185 | La bibliothèque ouvre demain à 9h et la réunion a lieu au 2ème étage. |
| supertonic | pt | 5.92 | 0.91 | 0.153 | 0.058 | A biblioteca abre amanhã às 9 horas e a reunião é no segundo andar. |
| supertonic | ru | 6.37 | 0.92 | 0.144 | 0.077 | Библиотека открывается завтра в 9 утра, а встреча проходит на втором э |
| supertonic | ja | 5.92 | 0.89 | 0.151 | 0.125 | 図書館は明日の朝9時に開き会議は2回で行われます。 |
| supertonic | de | 5.79 | 0.88 | 0.152 | 0.052 | Die Bibliothek öffnet morgen um 9 Uhr und das Treffen ist im zweiten S |
| supertonic | ko | 5.25 | 0.82 | 0.157 | 0.12 | 도서관은 내일 아침 9시에 열고 회의는 2층에서 열립니다. |
| kokoro | en | 4.05 | 4.36 | 1.076 | 0.123 | The library at 9 tomorrow morning, and the meeting is on the second fl |
| kokoro | zh | 4.27 | 4.51 | 1.056 | 0.556 | 圖書館明天早上九點開門,會議在二樓舉行。 |
| pocket | en | 3.98 | 1.21 | 0.303 | 0.049 | The library opens at 9 tomorrow morning and the meeting is on the seco |

## Downloads

- supertonic: 128774318 bytes, sha256 82fa96f91c4ef8abaae3a14a3f4153facf88bed821d1f7331cec2700f432c427, unpacked 145316356 bytes, 
- kokoro: 147052523 bytes, sha256 259c9c8bc906d6078e4e0570421885dabb68b539c2f970fcbb890a58eeaf3e9c, unpacked 215227172 bytes, 
- pocket: 98337865 bytes, sha256 f4da7c7bd465f7b91e89191487fe90504396a51d6f0bcf94d0787633e2657293, unpacked 203216213 bytes, 
- whisper: 639387718 bytes, sha256 486a46afbb7ba798507190ffe02fea2dd726049af212e774537efac6afb210a6, unpacked 1344966809 bytes, 
- android_static_aar: 42076452 bytes, sha256 0a8a733aeec4da28f0a22375606ee1c7d8b9c7125babd707a9a0d4e3a3975087 
- android_static_tar: 38007270 bytes, sha256 f2959b88ede92654116c19da10b0acc25022bbe399c289c257e080be3b15d77b 
