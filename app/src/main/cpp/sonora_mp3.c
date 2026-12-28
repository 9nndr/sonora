#include <jni.h>
#include <stdint.h>
#include <stdlib.h>
#include "lame.h"

#define NATIVE(name) Java_dev_sonora_player_core_media_NativeLame_##name

typedef struct {
    lame_t lame;
    int channels;
} encoder_t;

JNIEXPORT jlong JNICALL NATIVE(open)(JNIEnv *env, jobject self, jint sampleRate, jint channels, jint kbps) {
    (void)env; (void)self;
    if (sampleRate <= 0 || (channels != 1 && channels != 2) || kbps < 8 || kbps > 320) return 0;
    encoder_t *enc = calloc(1, sizeof(*enc));
    if (!enc) return 0;
    enc->channels = channels;
    enc->lame = lame_init();
    if (!enc->lame) {
        free(enc);
        return 0;
    }
    lame_set_in_samplerate(enc->lame, sampleRate);
    lame_set_num_channels(enc->lame, channels);
    lame_set_mode(enc->lame, channels == 1 ? MONO : JOINT_STEREO);
    lame_set_brate(enc->lame, kbps);
    lame_set_VBR(enc->lame, vbr_off);
    lame_set_quality(enc->lame, 3);
    lame_set_bWriteVbrTag(enc->lame, 0);
    lame_set_write_id3tag_automatic(enc->lame, 0);
    if (lame_init_params(enc->lame) < 0) {
        lame_close(enc->lame);
        free(enc);
        return 0;
    }
    return (jlong)(intptr_t)enc;
}

/* pcm is interleaved by channel count; returns bytes written to out, or a negative LAME error. */
JNIEXPORT jint JNICALL NATIVE(encode)(JNIEnv *env, jobject self, jlong handle, jshortArray pcm, jint frames, jbyteArray out) {
    (void)self;
    encoder_t *enc = (encoder_t *)(intptr_t)handle;
    if (!enc || frames < 0 || (jlong)frames * enc->channels > (*env)->GetArrayLength(env, pcm)) return -100;
    if (frames == 0) return 0;
    jshort *in = (*env)->GetShortArrayElements(env, pcm, NULL);
    if (!in) return -101;
    jbyte *dst = (*env)->GetByteArrayElements(env, out, NULL);
    if (!dst) {
        (*env)->ReleaseShortArrayElements(env, pcm, in, JNI_ABORT);
        return -101;
    }
    const int capacity = (*env)->GetArrayLength(env, out);
    const int written = enc->channels == 2
        ? lame_encode_buffer_interleaved(enc->lame, in, frames, (unsigned char *)dst, capacity)
        : lame_encode_buffer(enc->lame, in, in, frames, (unsigned char *)dst, capacity);
    (*env)->ReleaseByteArrayElements(env, out, dst, 0);
    (*env)->ReleaseShortArrayElements(env, pcm, in, JNI_ABORT);
    return written;
}

JNIEXPORT jint JNICALL NATIVE(flush)(JNIEnv *env, jobject self, jlong handle, jbyteArray out) {
    (void)self;
    encoder_t *enc = (encoder_t *)(intptr_t)handle;
    if (!enc) return -100;
    jbyte *dst = (*env)->GetByteArrayElements(env, out, NULL);
    if (!dst) return -101;
    const int written = lame_encode_flush(enc->lame, (unsigned char *)dst, (*env)->GetArrayLength(env, out));
    (*env)->ReleaseByteArrayElements(env, out, dst, 0);
    return written;
}

JNIEXPORT void JNICALL NATIVE(close)(JNIEnv *env, jobject self, jlong handle) {
    (void)env; (void)self;
    encoder_t *enc = (encoder_t *)(intptr_t)handle;
    if (!enc) return;
    lame_close(enc->lame);
    free(enc);
}
