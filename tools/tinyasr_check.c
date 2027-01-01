/* Host check for the vendored TinyASR library and the pinned model files.
 * Usage: tinyasr_check model.tzf silero_vad.onnx speech.wav lang [lang...]
 * Confirms that the pack accepts every language, then prints the first one's transcript as JSON,
 * and the events of a live session with the same audio after "live: ". */
#include <stdio.h>
#include <stdint.h>
#include <stdlib.h>
#include "tinyasr.h"

int main(int argc, char **argv) {
    char err[256] = "";
    if (argc < 5) return 2;
    tinyasr_models *models = tinyasr_load_file(argv[1], argv[2], err, sizeof err);
    if (!models) { fprintf(stderr, "%s\n", err); return 1; }
    uint32_t count = tinyasr_lang_count(models);
    if (count < (uint32_t)(argc - 4)) {
        fprintf(stderr, "Expected at least %d languages, found %u\n", argc - 4, count);
        return 1;
    }
    if (count != (uint32_t)(argc - 4)) {
        fprintf(stderr, "Pack lists %u languages:", count);
        for (uint32_t j = 0; j < count; j++) fprintf(stderr, " %s", tinyasr_lang(models, j));
        fprintf(stderr, "\n");
    }
    for (int i = argc - 1; i >= 4; i--) {
        tinyasr_file *file = tinyasr_file_new(models, argv[i], 0, err, sizeof err);
        if (!file) { fprintf(stderr, "%s: %s\n", argv[i], err); return 1; }
        if (i == 4) {
            /* The test recording is 16 kHz mono PCM16 with a plain 44-byte header. */
            static int16_t pcm[16000 * 60];
            static float samples[16000 * 60];
            FILE *wav = fopen(argv[3], "rb");
            if (!wav || fseek(wav, 44, SEEK_SET)) return 1;
            size_t count = fread(pcm, sizeof *pcm, sizeof pcm / sizeof *pcm, wav);
            fclose(wav);
            for (size_t n = 0; n < count; n++) samples[n] = pcm[n] / 32768.0f;
            tinyasr_file_push(file, samples, count);
            tinyasr_file_finish(file);
            for (const char *piece; (piece = tinyasr_file_next(file));) puts(piece);
            tinyasr_session *session = tinyasr_session_new(models, argv[i], NULL, 0, 0, err, sizeof err);
            if (!session) { fprintf(stderr, "%s: %s\n", argv[i], err); return 1; }
            for (size_t n = 0; n < count; n += 1600) {
                size_t chunk = count - n < 1600 ? count - n : 1600;
                printf("live: %s\n", tinyasr_session_push(session, samples + n, chunk));
            }
            printf("live: %s\n", tinyasr_session_finish(session));
            tinyasr_session_free(session);
        }
        tinyasr_file_free(file);
    }
    tinyasr_free(models);
    return 0;
}
