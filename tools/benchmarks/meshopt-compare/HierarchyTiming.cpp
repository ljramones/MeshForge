// Materialize meshoptimizer v1.0 clodBuild's output using the same draw preparation as P10.
// This adapter links to the unmodified P10 reference library.
#include "meshoptimizer.h"
#include "clusterlod.h"
#include <chrono>
#include <cstdio>
#include <exception>
#include <utility>
#include <vector>

namespace {
using Indices = std::vector<unsigned>;
constexpr unsigned maxVertices = 64, maxTriangles = 124, targetGroup = 16;
clodConfig hierarchyConfig()
{
    clodConfig config = clodDefaultConfig(maxTriangles);
    // These Flex parameters are exactly meshopt_buildMeshlets(..., 64, 124, 0).
    config.max_vertices = maxVertices;
    config.min_triangles = maxTriangles;
    config.cluster_split_factor = 0.f;
    config.partition_size = targetGroup;
    config.simplify_permissive = false;
    config.simplify_fallback_sloppy = false;

    return config;
}

// P12 times the pinned serial builder with its complete output retained across draws.
struct TimedHierarchy {
    struct Cluster {
        unsigned draw;
        int level, group, refined;
        size_t vertices;
        clodBounds bounds, parent;
        Indices indices;
    };
    std::vector<Cluster> clusters;
    int groupCount = 0;
    void append(const clodMesh& m, unsigned draw, const Indices& original) {
        clodBuild(hierarchyConfig(), m, [&](clodGroup group, const clodCluster* children, size_t count) {
            int id = groupCount++;
            for (size_t i = 0; i < count; ++i) {
                const auto& c = children[i];
                Cluster result{draw, group.depth, id, c.refined, c.vertex_count, c.bounds, group.simplified, {}};
                result.indices.reserve(c.index_count);
                for (size_t j = 0; j < c.index_count; ++j) result.indices.push_back(original[c.indices[j]]);
                clusters.push_back(std::move(result));
            }
            return id;
        });
    }
};


void build(const char* asset, const float* xyz, int vertexCount, const float* attrs, int width,
           const unsigned* indices, const int* ends, int draws, bool report) {
    using Clock = std::chrono::steady_clock;
    const auto startTime = Clock::now();
    TimedHierarchy timed;
    // Do not merge materials. Keep a position shared between draws locked on *both*
    // sides, including split UV/normal vertices with different source indices.
    Indices canonical(vertexCount);
    meshopt_generatePositionRemap(canonical.data(), xyz, vertexCount, 12);
    std::vector<int> owner(vertexCount, -1);
    for (int d = 0, i = 0; d < draws; ++d) {
        for (; i < ends[d]; ++i) {
            int& first = owner[canonical[indices[i]]];
            if (first == -1) first = d;
            else if (first != d) first = -2;
        }
    }
    std::vector<int> local(vertexCount, -1);
    const float weights[] = {1, 1, 1, 1, 1};
    for (int d = 0; d < draws; ++d) {
        int start = d == 0 ? 0 : ends[d-1];
        // Compact each draw in first-use order. This keeps native sparse group work
        // independent of the vertex count of unrelated materials.
        Indices corners, source;
        corners.reserve(ends[d] - start);
        std::vector<float> positions, attributes;
        std::vector<unsigned char> locks;
        for (int i = start; i < ends[d]; ++i) {
            unsigned v = indices[i];
            if (local[v] < 0) {
                local[v] = int(source.size());
                source.push_back(v);
                positions.insert(positions.end(), xyz + size_t(v)*3, xyz + size_t(v)*3 + 3);
                if (width) attributes.insert(attributes.end(), attrs + size_t(v)*width, attrs + size_t(v)*width + width);
                locks.push_back(owner[canonical[v]] == -2 ? meshopt_SimplifyVertex_Lock : 0);
            }
            corners.push_back(unsigned(local[v]));
        }
        for (unsigned v : source) local[v] = -1;
        clodMesh mesh{};
        mesh.indices = corners.data();
        mesh.index_count = corners.size();
        mesh.vertex_count = source.size();
        mesh.vertex_positions = positions.data();
        mesh.vertex_positions_stride = 12;
        mesh.vertex_attributes = attributes.data();
        mesh.vertex_attributes_stride = width * sizeof(float);
        mesh.attribute_weights = weights;
        mesh.attribute_count = width;
        mesh.vertex_lock = locks.data();
        timed.append(mesh, d, source);
    }
    const double ms = std::chrono::duration<double, std::milli>(Clock::now()-startTime).count();
    if (report) {
        size_t triangles = 0;
        for (const auto& c : timed.clusters) triangles += c.indices.size()/3;
        printf("%s\t%zu\t%zu\t%.3f\n", asset, timed.clusters.size(), triangles, ms);
        fflush(stdout);
    }
}
} // namespace

// Same C ABI as P10's loader. First warm the same asset, then time a fresh build.
extern "C" int clusterReference(const char* asset, int, const float* xyz, int vertexCount,
    const float* attrs, int width, const unsigned* indices, int, const int* ends, int draws) {
    try {
        build(asset, xyz, vertexCount, attrs, width, indices, ends, draws, false);
        build(asset, xyz, vertexCount, attrs, width, indices, ends, draws, true);
        return 0;
    } catch (const std::exception& e) {
        fprintf(stderr, "%s: %s\n", asset, e.what());
        return 1;
    }
}
