#pragma once
#include <cstdint>
#include <string>
#include <vector>
#include <unordered_map>
#include <unordered_set>
#include <memory>

namespace endpix {

// 地图文档: 32x32 tile 稀疏分块 + 图层 + 瓦片集 + 按笔撤销.
// 纯数据, 不碰 GL; 由渲染线程独占访问(跨线程请求走 Engine 队列).
class MapDoc {
public:
    static constexpr int CHUNK = 32;
    static constexpr int CHUNK_TILES = CHUNK * CHUNK;

    struct MapObject {
        int id = 0;
        int x = 0, y = 0, w = 1000, h = 1000;   // 千分之一 tile 单位
        std::string name, type, props;
    };

    struct TileProp {
        std::string name, tags;
        int flags = 0;   // bit0 实心 / bit1 水 / bit2 危险
    };

    // Ground 层未填充连通区域(4 邻接): 外接框(含) + 格数 + 全部格子
    struct GroundFillRegion {
        int x0 = 0, y0 = 0, x1 = -1, y1 = -1, count = 0;
        std::vector<std::pair<int, int>> cells;
    };

    struct Layer {
        int type = 0;    // 0=瓦片层 1=触发器/对象层
        std::string name;
        std::vector<MapObject> objects;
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
    // 草稿空地图(临时工作区): 独立于 layers/layerCount, 不参与存档/导出/缩略图/图层列表.
    // 只在当前会话内存里存在, 用于自动平铺前先摆瓷砖做处理.
    static constexpr int SCRATCH_LAYER = 100;   // 虚拟层号: 撤销记录/脏块 key 用
    int scratchW = 0, scratchH = 0;             // 草稿地图自己的尺寸(格), 与当前地图独立
    Layer scratch;
    bool scratchVisible = false;
    bool scratchView = false;   // 当前视图是否切到了草稿地图(独立尺寸, 单层)
    // 组装块分层叠加显示: 当前活动层(scratch)之下/之上的其它组装块层只读快照, 不参与撤销/存档.
    struct ScratchOverlay {
        int w = 0, h = 0;
        std::unordered_map<uint64_t, std::vector<uint32_t>> chunks;
    };
    std::vector<ScratchOverlay> scratchBelow;
    std::vector<ScratchOverlay> scratchAbove;
    std::unordered_map<uint32_t, TileProp> tileProps;
    int nextObjectId = 1;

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
    // 清空版面内容: 所有图层地块 + 触发器对象; 保留尺寸/图层结构/地块集; 不可撤销
    void clearContent();
    // 调整地图瓦片尺寸(内容按锚点 ax/ay 0..2 对齐; 裁切/新增空白; 不可撤销)
    void resizeTiles(int newW, int newH, int ax, int ay);
    // 调整草稿地图尺寸(内容按锚点 ax/ay 对齐; 仅草稿层, 不可撤销)
    void resizeScratch(int newW, int newH, int ax, int ay);

    // 草稿层(虚拟层号 SCRATCH_LAYER): 清空/统计; 写入走 set(SCRATCH_LAYER,...)
    void scratchClear();
    void scratchDropHistory();
    int scratchCount() const;

    uint32_t get(int layer, int x, int y) const;
    bool set(int layer, int x, int y, uint32_t id);
    void fillRect(int layer, int x0, int y0, int x1, int y1, uint32_t id);
    int floodFill(int layer, int x, int y, uint32_t id);
    // 批量替换整层网格(导入 LDtk 等); ids 长度 = w*h, 0=空
    void setGrid(int layer, const uint32_t* ids, int w, int h);
    // 删除指定 tile id 集合在地图所有瓦片层(含草稿层)中已绘制的格子, 返回清除格数; 不记撤销
    int clearTileIds(const std::vector<uint32_t>& ids);

    // ---- 图层 / 触发器对象 / 瓦片属性 ----
    void addLayer(int type, const std::string& name);
    bool removeLayer(int idx);
    bool moveLayer(int from, int to);
    void setLayerName(int idx, const std::string& name);
    void setLayerOpacity(int idx, float opacity, bool record = false);
    void setLayerVisible(int idx, bool visible);
    void setLayerLocked(int idx, bool locked);
    void recordLayerOpacity(int idx, float oldOp, float newOp);
    int addObject(int layer, int x, int y, int w, int h,
                  const std::string& name, const std::string& type, const std::string& props);
    bool updateObject(int layer, const MapObject& obj);
    bool removeObject(int layer, int id);
    bool removeObjectSilent(int layer, int id);
    void recordObjectAdd(int layer, int id);
    void recordObjectUpdate(int layer, const MapObject& oldObj, const MapObject& newObj);
    const MapObject* findObject(int layer, int id) const;
    MapObject* findObjectForWrite(int layer, int id);
    const TileProp* tileProp(uint32_t id) const;
    void setTileProp(uint32_t id, const TileProp& prop);
    void removeTileProp(uint32_t id);
    // 小地图缩略图: 每 tile 采样图集中心像素, 自下而上合成; ARGB, 透明=空
    void thumbnail(int maxSide, std::vector<uint32_t>& out, int& ow, int& oh) const;
    // RW 风格 _map.png 底图: 按层每格取瓦片不透明像素均色, Items 层半透明叠加; 透明=空
    void minimapBase(int maxSide, int baseLayer, int itemsLayer,
                     std::vector<uint32_t>& out, int& ow, int& oh) const;
    // 查找某图层里指定 tile id 的格子: out = [count, x0,y0,id0, x1,y1,id1, ...]
    bool findTilesInLayer(int layer, const std::vector<uint32_t>& ids,
                          std::vector<int32_t>& out) const;
    /**
     * 外置/Base64 地块集在紧凑图集网格中的填充块(atlasCols/colOff/atlasRow/cols/rows).
     * 这些块内的地块即使图像像素全透明也算已填充地块, 不能当作空地块
     * (Ground 未填满检查/闪烁/导出前检查用). 由 Kotlin 分块元数据推送, 不落盘.
     */
    struct TileFillRect {
        int atlasCols = 0;
        int colOff = 0;
        int atlasRow = 0;
        int cols = 0;
        int rows = 0;
    };
    void setTileFillRects(std::vector<TileFillRect> rects) { tileFillRects = std::move(rects); }
    std::vector<TileFillRect> tileFillRects;

    // Ground 底图层: 名称 ground/set(不区分大小写)的第一个瓦片层; 无则 -1
    int groundLayerIndex() const;
    // 统计 Ground 层未填充格数(0 为空); firstX/firstY 为第一个未填充格, 已满为 -1
    void groundFillStats(int layer, int& missing, int& total,
                         int& firstX, int& firstY) const;
    // 统计并把未填充格按 4 邻接划分为连通区域(用于视角定位与红白闪烁范围)
    void groundFillRegions(int layer, int& missing, int& total,
                           std::vector<GroundFillRegion>& regions) const;
    // 统计未填充格横向段: runs = [y, x0, x1, ...] (地块坐标闭区间, 用于持续闪烁实时同步)
    void groundFillRuns(int layer, int& missing, int& total,
                        std::vector<int32_t>& runs) const;

    const std::vector<uint32_t>* chunk(int layer, int cx, int cy) const;
    std::vector<uint32_t>* chunkForWrite(int layer, int cx, int cy, bool createIfMissing);

    void setTileset(int w, int h, int cols, int rows, int margin, int spacing,
                    const uint32_t* argb, size_t argbLen,
                    const uint8_t* png, size_t pngLen);
    // 图集列数(oldCols→newCols, 像素位置不变): 把全图/草稿/叠加层/属性/撤销里的旧 tile id 重映射到新列宽
    void remapAtlasColumns(int oldCols, int oldRows, int newCols);

    // undo (按笔); layer 默认 -1 = activeLayer, 传 SCRATCH_LAYER 记录草稿层笔画
    void beginStroke(int layer = -1);
    // 多层同一笔: 一次撤销/重做同时恢复 layers 里的所有层(框选全部层 裁剪/删除/粘贴 用)
    void beginMultiStroke(const std::vector<int>& layers);
    void endStroke();
    void cancelStroke();
    bool undo();
    bool redo();
    int undoCount() const { return (int)undo_.size(); }
    int redoCount() const { return (int)redo_.size(); }
    void clearHistory();

    // 撤销/重做历史落盘(全步骤类型; 与 .emap 的 rev 对齐, 过期的自动丢弃)
    bool saveHistory(const std::string& path) const;
    int loadHistory(const std::string& path);
    // 草稿层(组装块/平铺化)撤销/重做历史落盘(仅 SCRATCH_LAYER 瓦片步; 与 .eps 网格校验)
    bool saveScratchHistory(const std::string& path) const;
    int loadScratchHistory(const std::string& path);
    uint64_t scratchContentHash() const;

    // EPM1 原子存读; 失败自动回退 .bak
    bool save(const std::string& path) const;
    bool load(const std::string& path);
    // 导出为自包含 TMX(单 tileset, 图集以 embedded_png 内嵌, 供模板/分享, 仍属 RW/Tiled 格式)
    bool exportTmx(const std::string& path) const;

    size_t tileCount() const;

private:
    // 图集瓦片是否含可见像素(空白/透明瓦片视为未填充); 按 atlasRev 缓存
    mutable uint32_t tileVisibleAtlasRev_ = 0xFFFFFFFFu;
    mutable std::unordered_map<uint32_t, uint8_t> tileVisibleCache_;
    bool tileHasVisiblePixels(uint32_t id) const;
    // 地块是否算已填充: 外置/Base64 块内一律算已填充; 其它按图集是否有不透明像素
    bool tileCountsAsFilled(uint32_t id) const;
    struct Change {
        uint32_t index;
        uint32_t oldId;
        uint32_t newId;
    };
    struct UndoStep {
        int kind = 0;                 // 0=瓦片, 1..=图层/对象/瓦片属性
        int layer = 0;
        std::vector<Change> changes;
        // 多层笔画: 与 changes 一一对应的层号; 空=全部用 layer(兼容单层步骤)
        std::vector<int> changeLayers;
        size_t bytes = 0;
        int a = 0, b = 0;             // 索引/对象 id
        float fOld = 0.f, fNew = 0.f;
        bool oldFlag = false, newFlag = false;
        bool hasOldObj = false, hasNewObj = false;
        bool hasOldProp = false, hasNewProp = false;
        std::string sOld, sNew;
        MapObject objOld, objNew;
        TileProp propOld, propNew;
        std::shared_ptr<Layer> layerSnap;
        int activeOld = 0, activeNew = 0;
    };

    bool recording_ = false;
    bool multiRecord_ = false;       // 多层笔画录制中
    int recordLayer_ = 0;
    std::vector<int> recordLayers_;  // 多层笔画允许写入的层
    std::vector<int> strokeLayers_;  // 多层笔画: 与 stroke_ 平行的层号
    std::vector<Change> stroke_;
    std::vector<UndoStep> undo_, redo_;
    size_t undoBytes_ = 0;

    void applyChange(const UndoStep& step, bool useOld);
    void applyMetaUndo(UndoStep& step, bool useOld);
    void pushUndo(UndoStep&& step);
    static void encodeStepV3(const UndoStep& st, std::vector<uint8_t>& out);
    static bool decodeStepV3(const uint8_t* d, size_t len, size_t& p, UndoStep& st,
                             int maxLayer, size_t maxCells, int& nextObjId);
};

} // namespace endpix
