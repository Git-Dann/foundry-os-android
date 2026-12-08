# On-phone transcription test (steps 7 and 16)

Measures how fast the Pixel transcribes by itself, so we can decide what runs on the phone and what goes to Foundry's worker. Nothing leaves the phone.

## 1. Get a model onto the phone (on the Mac)
Start with `small.en`; add `base.en` and `turbo` if you want to compare.
```sh
M=small.en
curl -LO https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-whisper-$M.tar.bz2
tar xjf sherpa-onnx-whisper-$M.tar.bz2
PKG=uk.co.gitwork.foundry.os.dev   # release build: uk.co.gitwork.foundry.os
adb push sherpa-onnx-whisper-$M /sdcard/Android/data/$PKG/files/models/
```
The folder needs `*-encoder*.onnx`, `*-decoder*.onnx` and `*-tokens.txt`. The int8 files are used when present.

## 2. Run it
1. Record 5+ minutes of normal speech (a meeting is ideal), or use an existing recording.
2. Settings → Device → **Test on-phone transcription**. Pick the model and recording, tap **Run test**.
3. Keep the screen on. It processes up to 5 minutes of audio.
4. **Copy result** and send it to Claude, with the server benchmark output.

## Reading the result
- **RTF** (real-time factor): time taken ÷ audio length. 0.5 means a 60-minute meeting takes 30 minutes.
- Under ~0.5 with `small.en`: the phone can transcribe overnight while charging.
- Over 1: leave transcription to Foundry's worker; use the phone for quick voice notes only.
- Watch the battery temperature: above ~42 °C Android throttles and longer runs get slower.

Models are big (small.en is ~360 MB). Delete them from the same folder when you're done.
