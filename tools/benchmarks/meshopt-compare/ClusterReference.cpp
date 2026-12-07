// Native measurement adapter for meshoptimizer v1.0's MIT-licensed demo/clusterlod.h.
// The upstream example builds the hierarchy; its callbacks supply the observations below.
#include "meshoptimizer.h"
#define CLUSTERLOD_IMPLEMENTATION
#include "clusterlod.h"

#include <array>
#include <cmath>
#include <chrono>
#include <cstdint>
#include <cstdio>
#include <cstdlib>
#include <fstream>
#include <map>
#include <stdexcept>
#include <string>

namespace {
constexpr unsigned maxVertices = 64, maxTriangles = 124, targetGroup = 16;
using Indices = std::vector<unsigned>;
using Histogram = std::map<size_t, size_t>;

void require(bool valid, const char* message)
{
    if (!valid)
        throw std::runtime_error(message);
}

// CRC32C of little-endian words. Hash memberships, topology and refinement IDs in
// emission order so repeated runs can detect changes hidden by aggregate counts.
struct Crc {
    uint32_t value = ~0u;
    void word(uint32_t word)
    {
        static const auto table = [] {
            std::array<uint32_t, 256> data{};
            for (unsigned i = 0; i < data.size(); ++i) {
                uint32_t v = i;
                for (int b = 0; b < 8; ++b) v = (v >> 1) ^ ((v & 1) ? 0x82f63b78u : 0);
                data[i] = v;
            }
            return data;
        }();
        value ^= word;
        for (int b = 0; b < 4; ++b) value = (value >> 8) ^ table[value & 255];
    }
};

std::string formatHistogram(const Histogram& sizes)
{
    std::string result;
    for (auto [size, frequency] : sizes) {
        if (!result.empty()) result += ',';
        result += std::to_string(size) + ":" + std::to_string(frequency);
    }
    return result.empty() ? "-" : result;
}

struct Partition {
    size_t clusters = 0, triangles = 0, groups = 0;
    Histogram sizes;
    Crc crc;
    // Optional little-endian fixture for timing both partition kernels on identical P10 input.
    std::ofstream fixture;
    void writeWords(const void* words, size_t count)
    {
        fixture.write(static_cast<const char*>(words), count * 4);
    }

    void measure(const clodMesh& m, unsigned draw)
    {
        size_t bound = meshopt_buildMeshletsBound(m.index_count, maxVertices, maxTriangles);
        std::vector<meshopt_Meshlet> meshlets(bound);
        Indices vertices(m.index_count);
        std::vector<unsigned char> trianglesLocal(m.index_count);
        size_t count = meshopt_buildMeshlets(meshlets.data(), vertices.data(), trianglesLocal.data(), m.indices,
            m.index_count, m.vertex_positions, m.vertex_count, 12, maxVertices, maxTriangles, 0.f);

        Indices positions(m.vertex_count), counts(count), corners;
        meshopt_generatePositionRemap(positions.data(), m.vertex_positions, m.vertex_count, 12);
        corners.reserve(m.index_count);
        crc.word(draw);
        for (size_t i = 0; i < count; ++i) {
            auto& ml = meshlets[i];
            auto* v = vertices.data() + ml.vertex_offset;
            auto* t = trianglesLocal.data() + ml.triangle_offset;
            meshopt_optimizeMeshlet(v, t, ml.triangle_count, ml.vertex_count);
            counts[i] = 3 * ml.triangle_count;
            crc.word(counts[i]);
            for (unsigned j = 0; j < counts[i]; ++j) {
                corners.push_back(positions[v[t[j]]]);
                crc.word(v[t[j]]);
            }
        }
        require(corners.size() == m.index_count, "leaf meshlets lost a triangle");
        Indices ids(count);
        size_t groupCount = meshopt_partitionClusters(ids.data(), corners.data(), corners.size(), counts.data(),
            count, m.vertex_positions, m.vertex_count, 12, targetGroup);
        if (fixture.is_open()) {
            const uint32_t header[] = {uint32_t(m.vertex_count), uint32_t(count), uint32_t(corners.size())};
            writeWords(header, 3);
            writeWords(m.vertex_positions, m.vertex_count * 3);
            writeWords(counts.data(), count);
            writeWords(corners.data(), corners.size());
        }
        std::vector<size_t> frequency(groupCount);
        for (unsigned id : ids) {
            frequency.at(id)++;
            crc.word(id);
        }
        for (size_t size : frequency) {
            require(size > 0 && size <= targetGroup + targetGroup / 3, "invalid native partition size");
            sizes[size]++;
        }
        clusters += count;
        triangles += corners.size() / 3;
        groups += groupCount;
    }
};

struct Level {
    size_t clusters = 0, triangles = 0, terminalClusters = 0, terminalTriangles = 0;
    size_t links = 0, violations = 0;
    float maxError = 0, terminalError = 0;
    Histogram sizes;
    Crc crc;
};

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

void hierarchy(const clodMesh& m, unsigned draw, std::vector<Level>& levels)
{
    clodConfig config = hierarchyConfig();
    struct Group { int depth; std::vector<float> childErrors; bool terminal; };
    std::vector<Group> groups;
    size_t emitted = 0;
    size_t built = clodBuild(config, m, [&](clodGroup group, const clodCluster* children, size_t count) {
        size_t depth = size_t(group.depth);
        if (levels.size() <= depth) levels.resize(depth + 1);
        Level& level = levels[depth];
        bool terminal = group.simplified.error == FLT_MAX;
        Group record{group.depth, {}, terminal};
        record.childErrors.reserve(count);
        level.sizes[count]++;
        level.crc.word(draw);
        level.crc.word(unsigned(count));
        level.crc.word(terminal);
        for (size_t i = 0; i < count; ++i) {
            const auto& cluster = children[i];
            float error = cluster.bounds.error; // Actual error of this cluster, even for terminal groups.
            require(std::isfinite(error) && error >= 0 && error < FLT_MAX, "invalid cluster error");
            require(cluster.index_count % 3 == 0 && cluster.index_count <= 3 * maxTriangles, "invalid cluster size");
            if (depth != 0) {
                const auto& finer = groups.at(cluster.refined);
                require(finer.depth + 1 == group.depth && !finer.terminal, "invalid refinement link");
                for (float finerError : finer.childErrors) {
                    ++level.links;
                    if (error < finerError) ++level.violations;
                }
            } else require(cluster.refined == -1 && error == 0, "invalid leaf");
            record.childErrors.push_back(error);
            size_t triangles = cluster.index_count / 3;
            ++level.clusters;
            level.triangles += triangles;
            level.maxError = std::max(level.maxError, error);
            if (terminal) {
                ++level.terminalClusters;
                level.terminalTriangles += triangles;
                level.terminalError = std::max(level.terminalError, error);
            }
            level.crc.word(unsigned(cluster.refined));
            level.crc.word(unsigned(triangles));
            uint32_t bits;
            memcpy(&bits, &error, sizeof(bits));
            level.crc.word(bits);
            for (size_t j = 0; j < cluster.index_count; ++j) level.crc.word(cluster.indices[j]);
        }
        emitted += count;
        groups.push_back(std::move(record));
        return int(groups.size() - 1);
    });
    require(emitted == built, "upstream callback cluster total differs from build total");
}

void printLevels(const char* asset, const std::vector<Level>& levels, size_t inputTriangles)
{
    size_t carryClusters = 0, carryTriangles = 0, previous = inputTriangles;
    float carryError = 0;
    for (size_t d = 0; d < levels.size(); ++d) {
        const auto& l = levels[d];
        size_t triangles = carryTriangles + l.triangles;
        require(d ? triangles <= previous : triangles == inputTriangles, "incorrect triangle total at cut");
        printf("%s\t%zu\t%zu\t%zu\t%zu\t%zu\t%zu\t%zu\t%.9g\t%zu\t%zu\t%s\t", asset, d,
            l.clusters, l.triangles, l.terminalClusters, l.terminalTriangles, carryClusters + l.clusters, triangles,
            std::max(carryError, l.maxError), l.links, l.violations, !l.links ? "n/a" : l.violations ? "no" : "yes");
        if (d && previous) printf("%.6f", 100.0 * double(previous - triangles) / double(previous));
        else printf("n/a");
        printf("\t%s\tcrc32c=%08x\n", formatHistogram(l.sizes).c_str(), ~l.crc.value);
        require(l.violations == 0, "nonmonotonic child-to-parent error");
        previous = triangles;
        carryTriangles += l.terminalTriangles;
        carryClusters += l.terminalClusters;
        carryError = std::max(carryError, l.terminalError);
    }
}

} // namespace

extern "C" int clusterReference(const char* asset, int clod, const float* xyz, int vertexCount,
    const float* attrs, int width, const unsigned* indices, int indexCount, const int* ends, int draws)
{
    try {
        using Clock = std::chrono::steady_clock;
        auto startTime = clod == 2 ? Clock::now() : Clock::time_point{};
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
        Partition partition;
        const char* directory = std::getenv("MESHFORGE_PARTITION_DUMP_DIR");
        if (!clod && directory) {
            partition.fixture.exceptions(std::ios::badbit | std::ios::failbit);
            partition.fixture.open(std::string(directory) + "/" + asset + ".partition", std::ios::binary);
            const uint32_t header[] = {0x50313101, uint32_t(draws)};
            partition.writeWords(header, 2);
        }
        std::vector<Level> levels(1);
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
            if (clod == 2) timed.append(mesh, d, source);
            else if (clod) hierarchy(mesh, d, levels);
            else partition.measure(mesh, d);
        }
        if (partition.fixture.is_open()) partition.fixture.close();
        if (clod == 2) {
            double ms = std::chrono::duration<double, std::milli>(Clock::now() - startTime).count();
            size_t triangles = 0;
            for (const auto& c : timed.clusters) triangles += c.indices.size()/3;
            printf("%s\t%zu\t%zu\t%.3f\n", asset, timed.clusters.size(), triangles, ms);
        } else if (clod) printLevels(asset, levels, indexCount / 3);
        else {
            require(partition.triangles == size_t(indexCount / 3), "input triangle count differs");
            printf("%s\t%zu\t%zu\t%zu\t%s\tcrc32c=%08x\n", asset, partition.clusters, partition.triangles,
                partition.groups, formatHistogram(partition.sizes).c_str(), ~partition.crc.value);
        }
        fflush(stdout);
        return 0;
    } catch (const std::exception& e) {
        fprintf(stderr, "%s: %s\n", asset, e.what());
        return 1;
    }
}
