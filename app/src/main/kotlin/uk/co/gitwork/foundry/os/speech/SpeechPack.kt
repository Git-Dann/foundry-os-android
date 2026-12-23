package uk.co.gitwork.foundry.os.speech

/** One file of a speech pack, pinned to an exact version by its SHA-256. */
data class PackFile(val path: String, val url: String, val bytes: Long, val sha256: String)

/**
 * The speech models the phone can hold. Nothing is bundled or fetched by itself: a pack is
 * downloaded when someone taps Download, and every file must match the hash here or it is
 * thrown away. Sources and licences: docs/status/dependencies.md.
 */
enum class SpeechPack(val dir: String, val files: List<PackFile>) {
    /** Speech to text (Parakeet, English), pause detection, and telling speakers apart. */
    TRANSCRIPTION("transcription", listOf(
        parakeet("encoder.int8.onnx", 652_282_309, "92a10bd9c23936ea0566c29f963bc57c2a5df4261b6a8921c39abea66557ca8b"),
        parakeet("decoder.int8.onnx", 7_257_753, "4d097bae3bac5c96018d5293ba39f1b657296102b142affda40378f38b020f41"),
        parakeet("joiner.int8.onnx", 1_739_080, "77a29f3e5ac7d37074e0af465391b80f314015d5b97f0f90c6c7767f1d56f428"),
        parakeet("tokens.txt", 9_384, "ec182b70dd42113aff6c5372c75cac58c952443eb22322f57bbd7f53977d497d"),
        PackFile("silero_vad.onnx", "$RELEASES/asr-models/silero_vad.onnx", 643_854, "9e2449e1087496d8d4caba907f23e0bd3f78d91fa552479bb9c23ac09cbb1fd6"),
        PackFile("segmentation.onnx", "$HF/sherpa-onnx-pyannote-segmentation-3-0/resolve/9403a6902bb58e3d5ae8c7e77c3422de279db2e0/model.int8.onnx",
            1_540_506, "d582f4b4c6b48205de7e0643c57df0df5615a3c176189be3fc461e9d18827b5d"),
        // The folder name is misspelt upstream.
        PackFile("speaker.onnx", "$RELEASES/speaker-recongition-models/nemo_en_titanet_small.onnx", 40_257_283, "ad4a1802485d8b34c722d2a9d04249662f2ece5d28a7a039063ca22f515a789e"),
    )),

    /**
     * A voice for spoken answers (Supertonic 2). It reads letters directly, so it needs no
     * pronunciation dictionary: sherpa-onnx 2 has none built in.
     */
    VOICE("voice", listOf(
        supertonic("duration_predictor.int8.onnx", 1_521_526, "6d556b3691165c364be91dc0bd894656b5949f5acd2750d8ec2f954010845011"),
        supertonic("text_encoder.int8.onnx", 27_431_318, "dd5f535ed629f7df86071043e15f541ce1b2ab7f1bdbce4c7892b307bca79fa3"),
        supertonic("vector_estimator.int8.onnx", 40_686_657, "9cce89801068dc998719fbc91777f99f3f4d16ee36592281f8703f32e305daa2"),
        supertonic("vocoder.int8.onnx", 25_977_132, "db99c36fb871fbfb128b903662995f2e22213e875f2434f319f8d10ee0f10e90"),
        supertonic("tts.json", 8_699, "ee531d9af9b80438a2ed703e22155ee6c83b12595ab22fd3bb6de94c7502fe96"),
        supertonic("unicode_indexer.bin", 262_144, "06557ec23778a2c67130a99e28f5f550b9598fc1f04049cbb35d864549913154"),
        supertonic("voice.bin", 517_168, "12e0919ffc641ff20858026a4c655fbd9e5c414800bb1b756c9d4011e2536325"),
    ));

    val bytes: Long get() = files.sumOf { it.bytes }
}

private const val HF = "https://huggingface.co/csukuangfj"
private const val RELEASES = "https://github.com/k2-fsa/sherpa-onnx/releases/download"

private fun parakeet(path: String, bytes: Long, sha: String) =
    PackFile(path, "$HF/sherpa-onnx-nemo-parakeet-tdt-0.6b-v2-int8/resolve/84b478d541cdbf0c296a7ab5f1e20a6f8f998114/$path", bytes, sha)

private fun supertonic(path: String, bytes: Long, sha: String) =
    PackFile(path, "https://huggingface.co/csukuangfj2/sherpa-onnx-supertonic-tts-int8-2026-03-06/resolve/5dec5897b86e2b293790eedb5e1f561a3295651f/$path", bytes, sha)
