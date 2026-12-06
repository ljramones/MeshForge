/* Independent runner for the unmodified upstream MikkTSpace reference.
 * Input and output are native-order 32-bit words written by MikkCompare.java. */
#define _POSIX_C_SOURCE 200809L
#include <stdio.h>
#include <stdlib.h>
#include <stdint.h>
#include <string.h>
#include <limits.h>
#include <time.h>
#include "mikktspace.h"

typedef struct {
    uint32_t corners;
    uint32_t *indices;
    float *vertices;
    FILE *output;
    float *frames;
} Mesh;

static Mesh *mesh(const SMikkTSpaceContext *context) { return context->m_pUserData; }
static int faces(const SMikkTSpaceContext *context) { return mesh(context)->corners / 3; }
static int corners(const SMikkTSpaceContext *context, int face) { return 3; }

static const float *vertex(const SMikkTSpaceContext *context, int face, int corner) {
    const Mesh *data = mesh(context);
    return data->vertices + (size_t)data->indices[3 * face + corner] * 8;
}

static void position(const SMikkTSpaceContext *ctx, float out[], int face, int corner) {
    memcpy(out, vertex(ctx, face, corner), 3 * sizeof(float));
}
static void normal(const SMikkTSpaceContext *ctx, float out[], int face, int corner) {
    memcpy(out, vertex(ctx, face, corner) + 3, 3 * sizeof(float));
}
static void uv(const SMikkTSpaceContext *ctx, float out[], int face, int corner) {
    memcpy(out, vertex(ctx, face, corner) + 6, 2 * sizeof(float));
}

static void tangent(const SMikkTSpaceContext *ctx, const float xyz[], float sign, int face, int corner) {
    /* MeshForge uses top-left UVs and defines B = w * cross(N,T) toward decreasing V. */
    const float frame[] = {xyz[0], xyz[1], xyz[2], -sign};
    if (fwrite(frame, sizeof(float), 4, mesh(ctx)->output) != 4) exit(1);
}

/* Store complete frames in the timed path. File I/O takes place outside the clock. */
static void bufferedTangent(const SMikkTSpaceContext *ctx, const float xyz[], float sign, int face, int corner) {
    float *frame = mesh(ctx)->frames + ((size_t)face * 3 + corner) * 4;
    memcpy(frame, xyz, 3 * sizeof(float));
    frame[3] = -sign;
}

static double seconds(void) {
    struct timespec t;
    if (clock_gettime(CLOCK_MONOTONIC, &t) != 0) exit(1);
    return (double)t.tv_sec + t.tv_nsec * 1e-9;
}

static int timeGrid(SMikkTSpaceContext *ctx) {
    double sum = 0;
    for (int iteration = 0; iteration < 15; iteration++) {
        int runs = 0;
        double start = seconds(), elapsed;
        do {
            if (!genTangSpaceDefault(ctx)) return 0;
            ++runs;
            elapsed = seconds() - start;
        } while (elapsed < (iteration < 5 ? 0.5 : 0.8));
        if (iteration >= 5) sum += 1000 * elapsed / runs;
    }
    printf("C reference mean %.6f ms/op (10 measurements)\n", sum / 10);
    return 1;
}

int main(int argc, char **argv) {
    int timed = argc == 4 && strcmp(argv[3], "--time-grid") == 0;
    if (!timed && argc != 3) return 1;
    FILE *input = fopen(argv[1], "rb");
    Mesh data = {0};
    uint32_t count;
    if (!input || fread(&count, 4, 1, input) != 1 || fread(&data.corners, 4, 1, input) != 1 ||
        data.corners > INT_MAX / 2 || data.corners % 3 != 0) return 1;
    data.vertices = calloc(count, 8 * sizeof(float));
    data.indices = calloc(data.corners, sizeof(uint32_t));
    if (!data.vertices || !data.indices || fread(data.vertices, 8 * sizeof(float), count, input) != count ||
        fread(data.indices, sizeof(uint32_t), data.corners, input) != data.corners) return 1;
    for (size_t k = 0; k < data.corners; ++k) if (data.indices[k] >= count) return 1;
    fclose(input);
    data.output = fopen(argv[2], "wb");
    if (!data.output) return 1;
    SMikkTSpaceInterface callbacks = {faces, corners, position, normal, uv, tangent, NULL};
    SMikkTSpaceContext ctx = {&callbacks, &data};
    int ok;
    if (timed) {
        data.frames = calloc(data.corners, 4 * sizeof(float));
        if (!data.frames) return 1;
        callbacks.m_setTSpaceBasic = bufferedTangent;
        ok = timeGrid(&ctx) && fwrite(data.frames, 4 * sizeof(float), data.corners, data.output) == data.corners;
        free(data.frames);
    } else {
        ok = genTangSpaceDefault(&ctx);
    }
    free(data.vertices);
    free(data.indices);
    return fclose(data.output) == 0 && ok ? 0 : 1;
}
