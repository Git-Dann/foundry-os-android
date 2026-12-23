# On-phone speech

The phone turns recordings into text, tells speakers apart, hears what you ask it, and speaks its answers. All of it runs on the phone, with no signal needed. English only.

## Set it up
1. Settings → On-phone speech → **Download** "Listening and transcripts" (703 MB). It waits for Wi-Fi unless you tap "Use mobile data".
2. Download "A voice for spoken answers" (96 MB) if you want answers read aloud.

Recordings you made before the download are transcribed once it finishes.

## What happens to a recording
1. When it ends, the phone transcribes it, showing a notification. Text appears on the recording's screen as it is made, then speakers are added.
2. If Android stops the work, or you start another recording, it carries on later from where it was.
3. If you send the recording to Foundry, the transcript goes with it, so Foundry can write the summary without transcribing it again.

**Keep on this phone only** (per recording, or for all new ones in Settings) means neither the sound nor the transcript is sent. The app checks when queueing and again when sending.

"Speaker 1" and "Speaker 2" are told apart by voice, not by name. Very short interjections can go to the wrong person. Check names and numbers before relying on them.

## How it works
| Job | Model |
|---|---|
| Speech to text | NVIDIA Parakeet TDT 0.6b v2, 8-bit |
| Finding pauses | Silero VAD |
| Who spoke when | pyannote segmentation 3.0 and NeMo TitaNet small |
| Speaking | Supertonic 2, 8-bit |

They run in sherpa-onnx. Each file is pinned to a version and a SHA-256 in `SpeechPack.kt`; anything that doesn't match is thrown away. Licences: [dependencies](../status/dependencies.md).

## Testing with the real models
`RealSpeechTest` is skipped unless these are set:

```sh
export FOUNDRY_SPEECH_MODELS=/path/models    # holds transcription/ and voice/, with the files SpeechPack.kt lists
export FOUNDRY_SPEECH_WAVS=/path/a.wav:/path/b.wav   # 16 kHz mono
export FOUNDRY_SHERPA_JNI=/path/lib          # from sherpa-onnx's desktop JNI release, same version
export LD_LIBRARY_PATH=$FOUNDRY_SHERPA_JNI
./gradlew :app:testDebugUnitTest --tests '*RealSpeechTest*' --rerun
```

On a 4-core x86 server on 2026-12-23, 54 seconds of conversation took 5.7 s to transcribe and 6.7 s to split by speaker. **It hasn't been timed on the Pixel.** Each transcript says how long it took.
