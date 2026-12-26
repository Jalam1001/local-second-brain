"""Makes test clips for the audio and video probe: speech on four topics, and clips of 10 s to 5 min."""
import json, os, subprocess, sys
out = sys.argv[1]; os.makedirs(out, exist_ok=True)
def run(*a): subprocess.run(a, check=True, stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
topics = {
    "weather": "Here is the weather forecast. Heavy rain and thunderstorms tomorrow, with strong wind in the afternoon.",
    "cake": "To bake a chocolate cake, mix flour, sugar, cocoa and eggs, then bake it in the oven for forty minutes.",
    "football": "What a goal! The home team scores in the last minute and wins the football match two to one.",
    "doctor": "Your appointment with the dentist is on Monday at nine in the morning. Please arrive ten minutes early.",
}
clips = {}
for k, t in topics.items():
    w = f"{out}/speech_{k}.wav"; run("espeak-ng", "-s", "150", "-w", w, t)
    clips[f"speech_{k}"] = w
# A tone sequence (music-like, no speech)
run("ffmpeg", "-y", "-f", "lavfi", "-i", "sine=frequency=440:duration=3", "-f", "lavfi", "-i", "sine=frequency=660:duration=3",
    "-filter_complex", "[0][1]concat=n=2:v=0:a=1", f"{out}/tones.wav"); clips["tones"] = f"{out}/tones.wav"
# Long speech for timing: repeat the four topics to 10, 30, 60, 120 and 300 seconds
base = f"{out}/base.wav"
run("ffmpeg", "-y", *sum([["-i", clips[f"speech_{k}"]] for k in topics], []), "-filter_complex", "concat=n=4:v=0:a=1", base)
for s in (10, 30, 60, 120, 300):
    p = f"{out}/speech_{s}s.wav"
    run("ffmpeg", "-y", "-stream_loop", "-1", "-i", base, "-t", str(s), "-ar", "16000", "-ac", "1", p); clips[f"speech_{s}s"] = p
# Videos: a moving test pattern with the long speech as sound, 10 s to 5 min, 1280x720 at 30 frames a second
for s in (10, 30, 60, 120, 300):
    p = f"{out}/video_{s}s.mp4"
    run("ffmpeg", "-y", "-f", "lavfi", "-i", f"testsrc2=size=1280x720:rate=30:duration={s}", "-stream_loop", "-1", "-i", base,
        "-t", str(s), "-c:v", "libx264", "-preset", "veryfast", "-pix_fmt", "yuv420p", "-c:a", "aac", "-shortest", p); clips[f"video_{s}s"] = p
# Short videos with clear content for a sanity check: a red ball on grass, a city at night (text + colours)
run("ffmpeg", "-y", "-f", "lavfi", "-i", "color=c=green:size=640x360:rate=25:duration=8", "-vf",
    "drawbox=x='mod(t*80,600)':y=150:w=60:h=60:color=red@1:t=fill", "-c:v", "libx264", "-pix_fmt", "yuv420p", f"{out}/video_redball.mp4")
clips["video_redball"] = f"{out}/video_redball.mp4"
run("ffmpeg", "-y", "-f", "lavfi", "-i", "color=c=0x101030:size=640x360:rate=25:duration=8", "-vf",
    "drawtext=text='HAPPY BIRTHDAY':fontcolor=yellow:fontsize=64:x=(w-text_w)/2:y=(h-text_h)/2", "-c:v", "libx264", "-pix_fmt", "yuv420p", f"{out}/video_birthday.mp4")
clips["video_birthday"] = f"{out}/video_birthday.mp4"
json.dump(clips, open(f"{out}/clips.json", "w"), indent=1)
print(json.dumps(clips, indent=1))
