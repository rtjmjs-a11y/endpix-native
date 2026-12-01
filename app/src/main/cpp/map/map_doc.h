#pragma once
#include <cstdint>
#include <string>
#include <vector>
#include <unordered_map>
#include <unordered_set>

namespace endpix {

// 地图文档: 32x32 tile 稀疏分块 + 图层 + 瓦片集 + 按笔撤销.
// 纯数据, 不碰 GL; 由渲染线程独占访问(跨线程请求走 Engine 队列).
class MapDoc {
public:
    static constexpr int CHUNK = 32;
    static constexpr int CHUNK_TILES = CHUNK * CHUNK;

    struct Layer {
        bool visible = true;
        bool locked = false;
        float opacity = 1.f;
        // key = chunkKey(cx,cy): (uint64_t)cy << 32 | (uint32_t)cx
        std::unordered_map<uint64_t, std::vector<uint32_t>> chunks;
    };

    int wTiles = 0, hTiles = 0;
    int tileW = 16, tileH = 16;
    int layerCount = 0, activeLayer = 0;
    std::vector<Layer> layers;

    // 瓦片集: 图集像素(ARGB) + 原始 PNG(持久化用)
    int tsW = 0, tsH = 0, tsCols = 0, tsRows = 0, tsMargin = 0, tsSpacing = 0;
    std::vector<uint32_t> atlas;
    std::vector<uint8_t> atlasPng;
    uint32_t atlasRev = 0;

    uint64_t rev = 1;
    // 渲染器待重建的 chunk; key = layerKey(layer,cx,cy)
    std::unordered_set<uint64_t> dirtyChunks;

    static uint64_t chunkKey(int cx, int cy) {
        return ((uint64_t)(uint32_t)cy << 32) | (uint32_t)cx;
    }
    static uint64_t layerChunkKey(int layer, int cx, int cy) {
        return ((uint64_t)(uint32_t)layer << 48) | ((uint64_t)(uint32_t)cy << 24) |
               (uint32_t)cx;
    }

    void create(int w, int h, int tw, int th, int layers);
    void clear();

    uint32_t get(int layer, int x, int y) const;
    bool set(int layer, int x, int y, uint32_t id);
    void fillRect(int layer, int x0, int y0, int x1, int y1, uint32_t id);
    int floodFill(int layer, int x, int y, uint32_t id);
    // 批量替换整层网格(导入 LDtk 等); ids 长度 = w*h, 0=空
    void setGrid(int layer, const uint32_t* ids, int w, int h);
    // 小地图缩略图: 每 tile 采样图集中心像素, 自下而上合成; ARGB, 透明=空
    void thumbnail(int maxSide, std::vector<uint32_t>& out, int& ow, int& oh) const;

    const std::vector<uint32_t>* chunk(int layer, int cx, int cy) const;
    std::vector<uint32_t>* chunkForWrite(int layer, int cx, int cy, bool createIfMissing);

    void setTileset(int w, int h, int cols, int rows, int margin, int spacing,
                    const uint32_t* argb, size_t argbLen,
                    const uint8_t* png, size_t pngLen);

    // undo (按笔)
    void beginStroke();
    void endStroke();
    void cancelStroke();
    void undo();
    void redo();
    int undoCount() const { return (int)undo_.size(); }
    int redoCount() const { return (int)redo_.size(); }
    void clearHistory();

    // EPM1 原子存读; 失败自动回退 .bak
    bool save(const std::string& path) const;
    bool load(const std::string& path);

    size_t tileCount() const;

private:
    struct Change {
        uint32_t index;
        uint32_t oldId;
        uint32_t newId;
    };
    struct UndoStep {
        int layer = 0;
        std::vector<Change> changes;
        size_t bytes = 0;
    };

    bool recording_ = false;
    int recordLayer_ = 0;
    std::vector<Change> stroke_;
    std::vector<UndoStep> undo_, redo_;
    size_t undoBytes_ = 0;

    void applyChange(const UndoStep& step, bool useOld);
    void pushUndo(UndoStep&& step);
};

} // namespace endpix
