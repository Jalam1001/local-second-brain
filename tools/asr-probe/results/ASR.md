# TinyASR next to Whisper small (v0.5.0 step 1, emulator)

Emulator: {'abis': 'x86_64', 'cpus': '4', 'cpu': 'model name\t: Android virtual processor', 'ram_kb': 'MemTotal:        8137024 kB'}
TinyASR commit c2e03f26442ab2e4b9e14c3919a85eede2f86d84, LICENSE: Apache License, Cargo: Apache-2.0
Build: {"x86_64-linux-android": {"build_s": 24.3, "static_lib_bytes": 29828948, "stripped_program_bytes": 2078992}, "aarch64-linux-android": {"build_s": 13.0, "static_lib_bytes": 29291488, "stripped_program_bytes": 1659792}}
Model files: {"en-ru-uk.tzf": {"download_bytes": 33400935, "unpacked_bytes": 38257705}, "silero_vad.onnx": {"download_bytes": 1936861, "unpacked_bytes": 2204103}}
Set: {"name": "LibriSpeech test-clean (people reading books aloud, CC BY 4.0)", "recordings": 80, "speakers": 40, "seconds": 826.7, "long": {"chapter": "2830/3980", "utterances": 77, "seconds": 390.3, "ref_words": 1122}}

## Short recordings
{
 "compared": 80,
 "tinyasr_wer": [
  0.0523,
  115,
  2200
 ],
 "whisper_wer": [
  0.0341,
  75,
  2200
 ],
 "audio_s": 826.7,
 "tinyasr_s": 32.5,
 "whisper_s": 353.4,
 "tinyasr_s_per_audio_min": 2.36,
 "whisper_s_per_audio_min": 25.65
}

## Long recording
{
 "seconds": 390.3,
 "ref_words": 1122,
 "tinyasr_wer": [
  0.0125,
  14,
  1122
 ],
 "tinyasr_words": 1121,
 "tinyasr_s": 13.443,
 "whisper_words": 83,
 "whisper_s": 19.245,
 "whisper_wer": [
  0.9278,
  1041,
  1122
 ]
}

## TinyASR memory and speed on the long recording, by threads
- threads 1: {"summary": true, "threads": 1, "load_s": 0.178, "audio_s": 390.31, "run_s": 19.434, "x_realtime": 20.1, "rss_start_kb": 3072, "rss_loaded_kb": 61332, "rss_peak_kb": 117208}
- threads 2: {"summary": true, "threads": 2, "load_s": 0.176, "audio_s": 390.31, "run_s": 12.652, "x_realtime": 30.8, "rss_start_kb": 3200, "rss_loaded_kb": 61320, "rss_peak_kb": 120512}
- threads 4: {"summary": true, "threads": 4, "load_s": 0.177, "audio_s": 390.31, "run_s": 13.443, "x_realtime": 29.0, "rss_start_kb": 3200, "rss_loaded_kb": 61608, "rss_peak_kb": 133408}

Whisper (app) memory after the short set: TOTAL PSS:  1182679            TOTAL RSS:  1311988      TOTAL SWAP (KB):        0

## Examples
- ref: HE BEGAN A CONFUSED COMPLAINT AGAINST THE WIZARD WHO HAD VANISHED BEHIND THE CURTAIN ON THE LEFT
  tinyasr: He began a confused complaint against the wizard, who had vanished behind the curtain on the left.
  whisper: He began a confused complaint against the wizard, who had vanished behind the curtain on the left.
- ref: HE WAS LIKE UNTO MY FATHER IN A WAY AND YET WAS NOT MY FATHER
  tinyasr: He was like unto my father in a way, and yet was not my father.
  whisper: He was likened to my father in a way, and yet was not my father.
- ref: ALSO A POPULAR CONTRIVANCE WHEREBY LOVE MAKING MAY BE SUSPENDED BUT NOT STOPPED DURING THE PICNIC SEASON
  tinyasr: Also a popular condrivens, whereby lovemaking may be suspended, but not stopped during the picnic season.
  whisper: Also a popular condrivens, whereby lovemaking may be suspended, but not stopped during the picnic season.
- ref: HARANGUE THE TIRESOME PRODUCT OF A TIRELESS TONGUE
  tinyasr: Her rang! The tiresome product of a tireless tongue.
  whisper: The tiresome product of a tireless tongue.
- ref: HERE SHE WOULD STAY COMFORTED AND SOOTHED AMONG THE LOVELY PLANTS AND RICH EXOTICS REJOICING THE HEART OF OLD TURNER THE GARDENER WHO SINCE POLLY'S FIRST RAPTUROUS ENTRANCE HAD TAKEN HER INTO HIS GOOD GRACES FOR ALL TIME
  tinyasr: Here she would stay, comforted and soothe among the lovely plants and rich exotics, rejoicing the heart of Old Turner, the gardener, who, since Polly's first rapturous entrance, had taken her into his good graces for all time.
  whisper: Here she would stay, comforted and soothed among the lovely plants and rich exotics, rejoicing the heart of old Turner the Gardener, who since Polly's first rapturous entrance had taken her into his good graces for all time.
- ref: EVERY CHANCE SHE COULD STEAL AFTER PRACTICE HOURS WERE OVER AND AFTER THE CLAMOROUS DEMANDS OF THE BOYS UPON HER TIME WERE FULLY SATISFIED WAS SEIZED TO FLY ON THE WINGS OF THE WIND TO THE FLOWERS
  tinyasr: Every chance she could steal after practice hours were over, and after the clamorous demands of the boys upon her time were fully satisfied, was ceased to fly on the wings of the wind to the flowers.
  whisper: Every chance she could steal after practice hours were over, and after the clamorous demands of the boys upon her time were fully satisfied, was seized to fly on the wings of the wind to the flowers.

## Errors
https://us.openslr.org/resources/12/test-clean.tar.gz: <urlopen error [SSL: CERTIFICATE_VERIFY_FAILED] certificate verify failed: Hostname mismatch, certificate is not valid for 'us.openslr.org'. (_ssl.c:1081)>
