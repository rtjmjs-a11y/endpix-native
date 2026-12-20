#include "map_doc.h"
#include <algorithm>
#include <cmath>
#include <cstring>
#include <cstdio>
#include <cctype>
#include <fcntl.h>
#include <unistd.h>
#include <sys/stat.h>
#include <zlib.h>

namespace endpix {

static constexpr uint32_t EPM_MAGIC = 0x314D5045u; // 'EPM1' little-endian bytes 45 50 4D 31
static constexpr uint32_t EPM_VERSION = 1u;
static constexpr size_t UNDO_MAX_BYTES = 64u * 1024u * 1024u;
static constexpr uint32_t EPM_EXT_MAGIC = 0x31584545u;   // 图层名/触发器/瓦片属性扩展块
static constexpr uint32_t EPM_REV_MAGIC = 0x31564552u;   // 'REV1': 尾部 rev, 供撤销历史对齐
static constexpr uint32_t HIST_MAGIC = 0x31545348u;      // 'HST1'
static constexpr uint32_t HIST_VERSION = 2u;             // v2: 每条变更带层号(多层单步撤销); 仍可读 v1
static constexpr size_t HIST_MAX_BYTES = 8u * 1024u * 1024u;

enum : int {
    UK_TILES = 0, UK_LAYER_ADD = 1, UK_LAYER_REMOVE = 2, UK_LAYER_MOVE = 3,
    UK_LAYER_NAME = 4, UK_LAYER_OPACITY = 5, UK_LAYER_VISIBLE = 6, UK_LAYER_LOCKED = 7,
    UK_OBJ_ADD = 8, UK_OBJ_UPDATE = 9, UK_OBJ_REMOVE = 10,
    UK_PROP_SET = 11, UK_PROP_REMOVE = 12
};

static size_t layerBytes(const MapDoc::Layer& l) {
    size_t n = sizeof(MapDoc::Layer) + l.name.capacity();
    for (const auto& o : l.objects)
        n += sizeof(MapDoc::MapObject) + o.name.capacity() + o.type.capacity() + o.props.capacity();
    for (const auto& kv : l.chunks)
        n += sizeof(uint64_t) + sizeof(std::vector<uint32_t>) + kv.second.capacity() * sizeof(uint32_t);
    return n;
}

static inline void putU32(std::vector<uint8_t>& b, uint32_t v) {
    b.push_back((uint8_t)(v & 255u));
    b.push_back((uint8_t)((v >> 8) & 255u));
    b.push_back((uint8_t)((v >> 16) & 255u));
    b.push_back((uint8_t)((v >> 24) & 255u));
}
static inline uint32_t getU32(const uint8_t* p) {
    return (uint32_t)p[0] | ((uint32_t)p[1] << 8) | ((uint32_t)p[2] << 16) |
           ((uint32_t)p[3] << 24);
}
static inline void putI32(std::vector<uint8_t>& b, int32_t v) { putU32(b, (uint32_t)v); }
static inline int32_t getI32(const uint8_t* p) { return (int32_t)getU32(p); }
static inline void putStr(std::vector<uint8_t>& b, const std::string& s) {
    putU32(b, (uint32_t)s.size());
    b.insert(b.end(), s.begin(), s.end());
}
static inline std::string getStr(const uint8_t* p, size_t avail, size_t& off) {
    if (off + 4 > avail) return {};
    const uint32_t n = getU32(p + off);
    off += 4;
    if (n > 4096 || off + n > avail) return {};
    std::string s((const char*)p + off, n);
    off += n;
    return s;
}

void MapDoc::clear() {
    wTiles = hTiles = 0;
    layerCount = 0;
    activeLayer = 0;
    layers.clear();
    scratch = Layer();
    scratchW = scratchH = 0;
    scratchVisible = false;
    scratchView = false;
    tsW = tsH = tsCols = tsRows = 0;
    tsMargin = tsSpacing = 0;
    atlas.clear();
    atlasPng.clear();
    atlasRev++;
    dirtyChunks.clear();
    rev++;
    tileProps.clear();
    nextObjectId = 1;
    clearHistory();
}

void MapDoc::create(int w, int h, int tw, int th, int layersN) {
    clear();
    wTiles = std::max(1, std::min(w, 16384));
    hTiles = std::max(1, std::min(h, 16384));
    tileW = std::max(1, std::min(tw, 256));
    tileH = std::max(1, std::min(th, 256));
    layerCount = std::max(1, std::min(layersN, 32));
    layers.resize((size_t)layerCount);
    for (int i = 0; i < layerCount; i++) {
        Layer& l = layers[(size_t)i];
        l.type = 0;
        l.name = "图层 " + std::to_string(i + 1);
        l.objects.clear();
        l.visible = true;
        l.locked = false;
        l.opacity = 1.f;
    }
    tileProps.clear();
    nextObjectId = 1;
    activeLayer = 0;
}

void MapDoc::resizeTiles(int newW, int newH, int ax, int ay) {
    newW = std::max(1, std::min(newW, 16384));
    newH = std::max(1, std::min(newH, 16384));
    ax = std::max(0, std::min(ax, 2));
    ay = std::max(0, std::min(ay, 2));
    if (newW == wTiles && newH == hTiles) return;
    const int dx = ((newW - wTiles) * ax) / 2;
    const int dy = ((newH - hTiles) * ay) / 2;
    for (Layer& lay : layers) {
        std::unordered_map<uint64_t, std::vector<uint32_t>> nc;
        for (const auto& kv : lay.chunks) {
            const int cx = (int)(uint32_t)(kv.first & 0xFFFFFFFFu);
            const int cy = (int)(uint32_t)(kv.first >> 32);
            const auto& src = kv.second;
            for (int ty = 0; ty < CHUNK; ty++) {
                const int gy = cy * CHUNK + ty;
                if (gy >= hTiles) break;
                for (int tx = 0; tx < CHUNK; tx++) {
                    const int gx = cx * CHUNK + tx;
                    if (gx >= wTiles) break;
                    const uint32_t id = src[(size_t)ty * CHUNK + tx];
                    if (!id) continue;
                    const int nx = gx + dx, ny = gy + dy;
                    if (nx < 0 || ny < 0 || nx >= newW || ny >= newH) continue;
                    const uint64_t nk = chunkKey(nx / CHUNK, ny / CHUNK);
                    auto it = nc.find(nk);
                    if (it == nc.end())
                        it = nc.emplace(nk, std::vector<uint32_t>(CHUNK_TILES, 0u)).first;
                    it->second[(size_t)(ny % CHUNK) * CHUNK + (nx % CHUNK)] = id;
                }
            }
        }
        lay.chunks.swap(nc);
        for (auto& o : lay.objects) { o.x += dx * 1000; o.y += dy * 1000; }
    }
    wTiles = newW;
    hTiles = newH;
    dirtyChunks.clear();
    clearHistory();
    rev++;
}

void MapDoc::resizeScratch(int newW, int newH, int ax, int ay) {
    newW = std::max(1, std::min(newW, 2048));
    newH = std::max(1, std::min(newH, 2048));
    ax = std::max(0, std::min(ax, 2));
    ay = std::max(0, std::min(ay, 2));
    const int oldW = scratchW > 0 ? scratchW : newW;
    const int oldH = scratchH > 0 ? scratchH : newH;
    if (newW == oldW && newH == oldH) return;
    const int dx = ((newW - oldW) * ax) / 2;
    const int dy = ((newH - oldH) * ay) / 2;
    std::unordered_map<uint64_t, std::vector<uint32_t>> nc;
    for (const auto& kv : scratch.chunks) {
        const int cx = (int)(uint32_t)(kv.first & 0xFFFFFFFFu);
        const int cy = (int)(uint32_t)(kv.first >> 32);
        const auto& src = kv.second;
        for (int ty = 0; ty < CHUNK; ty++) {
            const int gy = cy * CHUNK + ty;
            if (gy >= oldH) break;
            for (int tx = 0; tx < CHUNK; tx++) {
                const int gx = cx * CHUNK + tx;
                if (gx >= oldW) break;
                const uint32_t id = src[(size_t)ty * CHUNK + tx];
                if (!id) continue;
                const int nx = gx + dx, ny = gy + dy;
                if (nx < 0 || ny < 0 || nx >= newW || ny >= newH) continue;
                const uint64_t nk = chunkKey(nx / CHUNK, ny / CHUNK);
                auto it = nc.find(nk);
                if (it == nc.end())
                    it = nc.emplace(nk, std::vector<uint32_t>(CHUNK_TILES, 0u)).first;
                it->second[(size_t)(ny % CHUNK) * CHUNK + (nx % CHUNK)] = id;
            }
        }
    }
    scratch.chunks.swap(nc);
    scratchW = newW;
    scratchH = newH;
    dirtyChunks.clear();
    scratchDropHistory();
    rev++;
}

void MapDoc::clearContent() {
    for (int l = 0; l < layerCount && l < (int)layers.size(); l++) {
        Layer& lay = layers[(size_t)l];
        for (const auto& kv : lay.chunks) {
            const int cx = (int)(uint32_t)(kv.first & 0xFFFFFFFFu);
            const int cy = (int)(uint32_t)(kv.first >> 32);
            dirtyChunks.insert(layerChunkKey(l, cx, cy));
        }
        lay.chunks.clear();
        lay.objects.clear();
    }
    clearHistory();
    nextObjectId = 1;
    rev++;
}

// ---- 草稿空地图(独立尺寸的临时工作区) ----
void MapDoc::scratchClear() {
    for (const auto& kv : scratch.chunks) {
        const int cx = (int)(uint32_t)(kv.first & 0xFFFFFFFFu);
        const int cy = (int)(uint32_t)(kv.first >> 32);
        dirtyChunks.insert(layerChunkKey(SCRATCH_LAYER, cx, cy));
    }
    scratch.chunks.clear();
    rev++;
}

int MapDoc::scratchCount() const {
    int n = 0;
    for (const auto& kv : scratch.chunks)
        for (uint32_t v : kv.second) if (v) n++;
    return n;
}

void MapDoc::scratchDropHistory() {
    auto dropFrom = [&](std::vector<UndoStep>& v, bool adjustBytes) {
        for (size_t i = 0; i < v.size();) {
            if (v[i].kind == UK_TILES && v[i].layer == SCRATCH_LAYER) {
                if (adjustBytes) undoBytes_ -= std::min(undoBytes_, v[i].bytes);
                v.erase(v.begin() + (long)i);
            } else i++;
        }
    };
    dropFrom(undo_, true);
    dropFrom(redo_, false);
}

const std::vector<uint32_t>* MapDoc::chunk(int layer, int cx, int cy) const {
    if (layer == SCRATCH_LAYER) {
        auto it = scratch.chunks.find(chunkKey(cx, cy));
        return it == scratch.chunks.end() ? nullptr : &it->second;
    }
    if (layer < 0 || layer >= layerCount) return nullptr;
    const auto& m = layers[(size_t)layer].chunks;
    auto it = m.find(chunkKey(cx, cy));
    return it == m.end() ? nullptr : &it->second;
}

std::vector<uint32_t>* MapDoc::chunkForWrite(int layer, int cx, int cy, bool createIfMissing) {
    if (layer == SCRATCH_LAYER) {
        const uint64_t k = chunkKey(cx, cy);
        auto it = scratch.chunks.find(k);
        if (it != scratch.chunks.end()) return &it->second;
        if (!createIfMissing) return nullptr;
        auto& v = scratch.chunks[k];
        v.assign(CHUNK_TILES, 0u);
        return &v;
    }
    if (layer < 0 || layer >= layerCount) return nullptr;
    auto& m = layers[(size_t)layer].chunks;
    const uint64_t k = chunkKey(cx, cy);
    auto it = m.find(k);
    if (it != m.end()) return &it->second;
    if (!createIfMissing) return nullptr;
    auto& v = m[k];
    v.assign(CHUNK_TILES, 0u);
    return &v;
}

uint32_t MapDoc::get(int layer, int x, int y) const {
    if (layer == SCRATCH_LAYER) {
        if (x < 0 || y < 0 || x >= scratchW || y >= scratchH) return 0;
        const std::vector<uint32_t>* c = chunk(SCRATCH_LAYER, x / CHUNK, y / CHUNK);
        if (!c) return 0;
        return (*c)[(size_t)(y % CHUNK) * CHUNK + (x % CHUNK)];
    }
    if (layer < 0 || layer >= layerCount) return 0;
    if (x < 0 || y < 0 || x >= wTiles || y >= hTiles) return 0;
    const std::vector<uint32_t>* c = chunk(layer, x / CHUNK, y / CHUNK);
    if (!c) return 0;
    return (*c)[(size_t)(y % CHUNK) * CHUNK + (x % CHUNK)];
}

bool MapDoc::set(int layer, int x, int y, uint32_t id) {
    const bool isScratch = layer == SCRATCH_LAYER;
    if (!isScratch && (layer < 0 || layer >= layerCount)) return false;
    if (isScratch) {
        if (x < 0 || y < 0 || x >= scratchW || y >= scratchH) return false;
    } else if (x < 0 || y < 0 || x >= wTiles || y >= hTiles) return false;
    const int cx = x / CHUNK, cy = y / CHUNK;
    std::vector<uint32_t>* c = chunkForWrite(layer, cx, cy, id != 0);
    if (!c) {
        if (id == 0) return false;
        return false;
    }
    const size_t idx = (size_t)(y % CHUNK) * CHUNK + (x % CHUNK);
    const uint32_t old = (*c)[idx];
    if (old == id) return false;
    if (recording_ && (multiRecord_
            ? std::find(recordLayers_.begin(), recordLayers_.end(), layer) != recordLayers_.end()
            : layer == recordLayer_)) {
        const int rowStride = isScratch ? scratchW : wTiles;
        stroke_.push_back({(uint32_t)((uint32_t)y * (uint32_t)rowStride + (uint32_t)x), old, id});
        if (multiRecord_) strokeLayers_.push_back(layer);
    }
    (*c)[idx] = id;
    dirtyChunks.insert(layerChunkKey(layer, cx, cy));
    rev++;
    return true;
}

void MapDoc::fillRect(int layer, int x0, int y0, int x1, int y1, uint32_t id) {
    const bool isScratch = layer == SCRATCH_LAYER;
    if (!isScratch && (layer < 0 || layer >= layerCount)) return;
    const int lw = isScratch ? scratchW : wTiles;
    const int lh = isScratch ? scratchH : hTiles;
    if (x0 > x1) std::swap(x0, x1);
    if (y0 > y1) std::swap(y0, y1);
    x0 = std::max(0, x0); y0 = std::max(0, y0);
    x1 = std::min(lw - 1, x1); y1 = std::min(lh - 1, y1);
    if (x0 > x1 || y0 > y1) return;
    const bool own = !recording_;
    if (own) beginStroke(layer);
    for (int y = y0; y <= y1; y++)
        for (int x = x0; x <= x1; x++) set(layer, x, y, id);
    if (own) endStroke();
}

int MapDoc::floodFill(int layer, int x, int y, uint32_t id) {
    const bool isScratch = layer == SCRATCH_LAYER;
    if (!isScratch && (layer < 0 || layer >= layerCount)) return 0;
    const int lw = isScratch ? scratchW : wTiles;
    const int lh = isScratch ? scratchH : hTiles;
    if (x < 0 || y < 0 || x >= lw || y >= lh) return 0;
    const uint32_t from = get(layer, x, y);
    if (from == id) return 0;
    const bool own = !recording_;
    if (own) beginStroke(layer);
    std::vector<uint32_t> stack;
    stack.reserve(1024);
    const size_t maxCells = (size_t)lw * (size_t)lh;
    std::vector<uint64_t> seen((maxCells + 63) / 64, 0ull);
    auto mark = [&](uint32_t q) { seen[q >> 6] |= (1ull << (q & 63)); };
    auto was = [&](uint32_t q) { return ((seen[q >> 6] >> (q & 63)) & 1ull) != 0; };
    uint32_t seed = (uint32_t)y * (uint32_t)lw + (uint32_t)x;
    stack.push_back(seed);
    mark(seed);
    int changed = 0;
    while (!stack.empty()) {
        const uint32_t p = stack.back();
        stack.pop_back();
        const int px = (int)(p % (uint32_t)lw);
        const int py = (int)(p / (uint32_t)lw);
        if (px < 0 || py < 0 || px >= lw || py >= lh) continue;
        if (get(layer, px, py) != from) continue;
        if (!set(layer, px, py, id)) continue;
        changed++;
        if ((size_t)changed > maxCells) break;
        const uint32_t nb[4] = { p - 1u, p + 1u, p - (uint32_t)lw, p + (uint32_t)lw };
        const bool ok[4] = { px > 0, px + 1 < lw, py > 0, py + 1 < lh };
        for (int k = 0; k < 4; k++) {
            if (!ok[k] || was(nb[k])) continue;
            mark(nb[k]);
            stack.push_back(nb[k]);
        }
    }
    if (own) endStroke();
    return changed;
}

void MapDoc::beginStroke(int layer) {
    if (recording_) return;
    recording_ = true;
    multiRecord_ = false;
    recordLayers_.clear();
    strokeLayers_.clear();
    recordLayer_ = layer >= 0 ? layer : activeLayer;
    stroke_.clear();
}

void MapDoc::beginMultiStroke(const std::vector<int>& layers) {
    if (recording_) return;
    recording_ = true;
    multiRecord_ = true;
    recordLayers_ = layers;
    strokeLayers_.clear();
    recordLayer_ = layers.empty() ? activeLayer : layers[0];
    stroke_.clear();
}

void MapDoc::endStroke() {
    if (!recording_) return;
    recording_ = false;
    const bool multi = multiRecord_;
    multiRecord_ = false;
    recordLayers_.clear();
    if (stroke_.empty()) {
        strokeLayers_.clear();
        return;
    }
    UndoStep st;
    st.layer = recordLayer_;
    st.changes.swap(stroke_);
    if (multi) st.changeLayers.swap(strokeLayers_);
    else strokeLayers_.clear();
    st.bytes = st.changes.size() * sizeof(Change) + st.changeLayers.size() * sizeof(int) + 24;
    pushUndo(std::move(st));
}

void MapDoc::cancelStroke() {
    if (!recording_) return;
    recording_ = false;
    const bool multi = multiRecord_;
    multiRecord_ = false;
    recordLayers_.clear();
    if (stroke_.empty()) {
        strokeLayers_.clear();
        return;
    }
    UndoStep st;
    st.layer = recordLayer_;
    st.changes.swap(stroke_);
    if (multi) st.changeLayers.swap(strokeLayers_);
    else strokeLayers_.clear();
    applyChange(st, true);
}

void MapDoc::pushUndo(UndoStep&& st) {
    redo_.clear();
    undoBytes_ += st.bytes;
    undo_.push_back(std::move(st));
    while (undoBytes_ > UNDO_MAX_BYTES && undo_.size() > 1) {
        undoBytes_ -= undo_.front().bytes;
        undo_.erase(undo_.begin());
    }
}

void MapDoc::applyChange(const UndoStep& st, bool useOld) {
    const int n = (int)st.changes.size();
    const bool multi = !st.changeLayers.empty() && st.changeLayers.size() == st.changes.size();
    if (!multi) {
        const bool isScratch = st.layer == SCRATCH_LAYER;
        if (!isScratch && (st.layer < 0 || st.layer >= layerCount)) return;
    }
    // 撤销(useOld)按逆序回放: 同一格在一笔里改过多次(如先画中心再自动重排成边)时,
    // 正序会把旧值覆盖成中间值, 逆序才能回到落笔前的原值; 重做仍按正序到最终值.
    for (int ci = 0; ci < n; ci++) {
        const int idx = useOld ? (n - 1 - ci) : ci;
        const Change& ch = st.changes[(size_t)idx];
        const int layer = multi ? st.changeLayers[(size_t)idx] : st.layer;
        const bool isScratch = layer == SCRATCH_LAYER;
        if (!isScratch && (layer < 0 || layer >= layerCount)) continue;
        const int lw = isScratch ? scratchW : wTiles;
        const int lh = isScratch ? scratchH : hTiles;
        const int x = (int)(ch.index % (uint32_t)lw);
        const int y = (int)(ch.index / (uint32_t)lw);
        if (x < 0 || y < 0 || x >= lw || y >= lh) continue;
        const int cx = x / CHUNK, cy = y / CHUNK;
        std::vector<uint32_t>* c = chunkForWrite(layer, cx, cy, true);
        if (!c) continue;
        (*c)[(size_t)(y % CHUNK) * CHUNK + (x % CHUNK)] = useOld ? ch.oldId : ch.newId;
        dirtyChunks.insert(layerChunkKey(layer, cx, cy));
    }
    rev++;
}

bool MapDoc::undo() {
    if (undo_.empty()) return false;
    UndoStep st = std::move(undo_.back());
    undo_.pop_back();
    undoBytes_ -= std::min(undoBytes_, st.bytes);
    const bool structural = st.kind >= UK_LAYER_ADD && st.kind <= UK_LAYER_MOVE;
    if (st.kind == UK_TILES) applyChange(st, true);
    else applyMetaUndo(st, true);
    redo_.push_back(std::move(st));
    return structural;
}

bool MapDoc::redo() {
    if (redo_.empty()) return false;
    UndoStep st = std::move(redo_.back());
    redo_.pop_back();
    const bool structural = st.kind >= UK_LAYER_ADD && st.kind <= UK_LAYER_MOVE;
    if (st.kind == UK_TILES) applyChange(st, false);
    else applyMetaUndo(st, false);
    undoBytes_ += st.bytes;
    undo_.push_back(std::move(st));
    return structural;
}

void MapDoc::applyMetaUndo(UndoStep& st, bool useOld) {
    if (st.kind == UK_LAYER_ADD || st.kind == UK_LAYER_REMOVE) {
        if (useOld) {
            if (st.kind == UK_LAYER_ADD) {
                if (st.layer >= 0 && st.layer < layerCount) {
                    layers.erase(layers.begin() + st.layer);
                }
            } else if (st.layerSnap && st.layer >= 0 && st.layer <= layerCount) {
                layers.insert(layers.begin() + st.layer, *st.layerSnap);
            }
            activeLayer = st.activeOld;
        } else {
            if (st.kind == UK_LAYER_ADD) {
                if (st.layerSnap && st.layer >= 0 && st.layer <= layerCount) {
                    layers.insert(layers.begin() + st.layer, *st.layerSnap);
                }
            } else {
                if (st.layer >= 0 && st.layer < layerCount) {
                    layers.erase(layers.begin() + st.layer);
                }
            }
            activeLayer = st.activeNew;
        }
        layerCount = (int)layers.size();
        activeLayer = std::max(0, std::min(activeLayer, layerCount - 1));
        rev++;
        return;
    }
    if (st.kind == UK_LAYER_MOVE) {
        const int from = useOld ? st.b : st.a;
        const int to = useOld ? st.a : st.b;
        if (from >= 0 && from < layerCount && to >= 0 && to < layerCount && from != to) {
            Layer l = std::move(layers[(size_t)from]);
            layers.erase(layers.begin() + from);
            layers.insert(layers.begin() + to, std::move(l));
        }
        activeLayer = useOld ? st.activeOld : st.activeNew;
        activeLayer = std::max(0, std::min(activeLayer, layerCount - 1));
        rev++;
        return;
    }
    if (st.kind == UK_LAYER_NAME) {
        if (st.layer >= 0 && st.layer < layerCount)
            layers[(size_t)st.layer].name = useOld ? st.sOld : st.sNew;
        rev++;
        return;
    }
    if (st.kind == UK_LAYER_OPACITY) {
        if (st.layer >= 0 && st.layer < layerCount)
            layers[(size_t)st.layer].opacity = useOld ? st.fOld : st.fNew;
        rev++;
        return;
    }
    if (st.kind == UK_LAYER_VISIBLE) {
        if (st.layer >= 0 && st.layer < layerCount)
            layers[(size_t)st.layer].visible = useOld ? st.oldFlag : st.newFlag;
        rev++;
        return;
    }
    if (st.kind == UK_LAYER_LOCKED) {
        if (st.layer >= 0 && st.layer < layerCount)
            layers[(size_t)st.layer].locked = useOld ? st.oldFlag : st.newFlag;
        rev++;
        return;
    }
    if (st.kind == UK_OBJ_ADD) {
        if (st.layer < 0 || st.layer >= layerCount) return;
        auto& v = layers[(size_t)st.layer].objects;
        if (useOld) {
            for (size_t i = 0; i < v.size(); i++) {
                if (v[i].id == st.objNew.id) { v.erase(v.begin() + (long)i); break; }
            }
        } else if (st.hasNewObj) {
            bool exists = false;
            for (const auto& o : v) if (o.id == st.objNew.id) { exists = true; break; }
            if (!exists) {
                const int at = std::max(0, std::min(st.a, (int)v.size()));
                v.insert(v.begin() + at, st.objNew);
            }
        }
        rev++;
        return;
    }
    if (st.kind == UK_OBJ_UPDATE) {
        if (st.layer < 0 || st.layer >= layerCount) return;
        for (auto& o : layers[(size_t)st.layer].objects) {
            if (o.id == st.a) {
                const MapObject& src = useOld ? st.objOld : st.objNew;
                o.x = src.x; o.y = src.y; o.w = src.w; o.h = src.h;
                o.name = src.name; o.type = src.type; o.props = src.props;
                break;
            }
        }
        rev++;
        return;
    }
    if (st.kind == UK_OBJ_REMOVE) {
        if (st.layer < 0 || st.layer >= layerCount) return;
        auto& v = layers[(size_t)st.layer].objects;
        if (useOld) {
            bool exists = false;
            for (const auto& o : v) if (o.id == st.objOld.id) { exists = true; break; }
            if (!exists) {
                const int at = std::max(0, std::min(st.a, (int)v.size()));
                v.insert(v.begin() + at, st.objOld);
            }
        } else {
            for (size_t i = 0; i < v.size(); i++) {
                if (v[i].id == st.objOld.id) { v.erase(v.begin() + (long)i); break; }
            }
        }
        rev++;
        return;
    }
    if (st.kind == UK_PROP_SET) {
        if (useOld) {
            if (st.hasOldProp) tileProps[(uint32_t)st.a] = st.propOld;
            else tileProps.erase((uint32_t)st.a);
        } else {
            tileProps[(uint32_t)st.a] = st.propNew;
        }
        rev++;
        return;
    }
    if (st.kind == UK_PROP_REMOVE) {
        if (useOld) tileProps[(uint32_t)st.a] = st.propOld;
        else tileProps.erase((uint32_t)st.a);
        rev++;
    }
}

void MapDoc::clearHistory() {
    recording_ = false;
    multiRecord_ = false;
    recordLayers_.clear();
    strokeLayers_.clear();
    stroke_.clear();
    undo_.clear();
    redo_.clear();
    undoBytes_ = 0;
}

void MapDoc::setGrid(int layer, const uint32_t* ids, int w, int h) {
    if (layer < 0 || layer >= layerCount || !ids || w <= 0 || h <= 0) return;
    const int useW = std::min(w, wTiles), useH = std::min(h, hTiles);
    const int cw = (useW + CHUNK - 1) / CHUNK;
    const int ch = (useH + CHUNK - 1) / CHUNK;
    Layer& lay = layers[(size_t)layer];
    for (auto& kv : lay.chunks) {
        const int cx = (int)(uint32_t)(kv.first & 0xFFFFFFFFu);
        const int cy = (int)(uint32_t)(kv.first >> 32);
        dirtyChunks.insert(layerChunkKey(layer, cx, cy));
    }
    lay.chunks.clear();
    std::vector<uint32_t> v(CHUNK_TILES, 0u);
    for (int cy = 0; cy < ch; cy++) {
        for (int cx = 0; cx < cw; cx++) {
            std::fill(v.begin(), v.end(), 0u);
            bool any = false;
            for (int ty = 0; ty < CHUNK; ty++) {
                const int gy = cy * CHUNK + ty;
                if (gy >= useH) break;
                const uint32_t* row = ids + (size_t)gy * (size_t)w;
                for (int tx = 0; tx < CHUNK; tx++) {
                    const int gx = cx * CHUNK + tx;
                    if (gx >= useW) break;
                    const uint32_t id = row[gx];
                    v[(size_t)ty * CHUNK + tx] = id;
                    if (id) any = true;
                }
            }
            if (any) {
                lay.chunks[chunkKey(cx, cy)] = v;
                dirtyChunks.insert(layerChunkKey(layer, cx, cy));
            }
        }
    }
    rev++;
}

void MapDoc::thumbnail(int maxSide, std::vector<uint32_t>& out, int& ow, int& oh) const {
    out.clear();
    ow = oh = 0;
    if (wTiles <= 0 || hTiles <= 0) return;
    const int mapWpx = wTiles * tileW;
    const int mapHpx = hTiles * tileH;
    if (mapWpx <= 0 || mapHpx <= 0) return;
    const int ms = std::max(16, std::min(maxSide, 512));
    const float scale = std::min(1.f, (float)ms / (float)std::max(mapWpx, mapHpx));
    ow = std::max(1, (int)std::lround(mapWpx * scale));
    oh = std::max(1, (int)std::lround(mapHpx * scale));
    out.assign((size_t)ow * (size_t)oh, 0u);
    const int cols = std::max(1, tsCols);
    const int rows = std::max(1, tsRows);
    const bool hasAtlas = tsW > 0 && tsH > 0 && !atlas.empty();
    if (!hasAtlas) return;
    for (int oy = 0; oy < oh; oy++) {
        const int wy = (int)((int64_t)oy * mapHpx / oh);
        const int ty = wy / tileH;
        const int ly = wy - ty * tileH;
        for (int ox = 0; ox < ow; ox++) {
            const int wx = (int)((int64_t)ox * mapWpx / ow);
            const int tx = wx / tileW;
            const int lx = wx - tx * tileW;
            uint32_t dst = 0;
            for (int l = 0; l < layerCount; l++) {
                const Layer& lay = layers[(size_t)l];
                if (!lay.visible || lay.opacity <= 0.001f) continue;
                const uint32_t id = get(l, tx, ty);
                if (!id) continue;
                const int li = (int)id - 1;
                if (li < 0) continue;
                const int row = li / cols, col = li % cols;
                if (row >= rows) continue;
                const int ax = tsMargin + col * (tileW + tsSpacing) + lx;
                const int ay = tsMargin + row * (tileH + tsSpacing) + ly;
                if (ax < 0 || ay < 0 || ax >= tsW || ay >= tsH) continue;
                const uint32_t s = atlas[(size_t)ay * (size_t)tsW + (size_t)ax];
                const int sa = (int)((s >> 24) & 255u);
                if (sa <= 0) continue;
                const int dr = (int)((dst >> 16) & 255u), dg = (int)((dst >> 8) & 255u),
                          db = (int)(dst & 255u);
                const int sr = (int)((s >> 16) & 255u), sg = (int)((s >> 8) & 255u),
                          sb = (int)(s & 255u);
                const int rr = (sr * sa + dr * (255 - sa)) / 255;
                const int gg = (sg * sa + dg * (255 - sa)) / 255;
                const int bb = (sb * sa + db * (255 - sa)) / 255;
                const int da = std::max(sa, (int)((dst >> 24) & 255u));
                dst = ((uint32_t)da << 24) | ((uint32_t)rr << 16) | ((uint32_t)gg << 8) |
                      (uint32_t)bb;
                if (sa >= 250) break;
            }
            out[(size_t)oy * (size_t)ow + (size_t)ox] = dst;
        }
    }
}

void MapDoc::minimapBase(int maxSide, int baseLayer, int itemsLayer,
                        std::vector<uint32_t>& out, int& ow, int& oh) const {
    out.clear();
    ow = oh = 0;
    if (wTiles <= 0 || hTiles <= 0 || layerCount <= 0) return;
    auto validTileLayer = [&](int l) {
        return l >= 0 && l < layerCount && layers[(size_t)l].type == 0;
    };
    // 未指定底图层时: 优先可见的 set/Ground, 否则第一个可见瓦片层, 否则第一个瓦片层
    if (!validTileLayer(baseLayer)) {
        baseLayer = -1;
        for (int pass = 0; pass < 3 && baseLayer < 0; pass++) {
            for (int l = 0; l < layerCount; l++) {
                if (layers[(size_t)l].type != 0) continue;
                if (pass < 2 && !layers[(size_t)l].visible) continue;
                if (pass == 0) {
                    const std::string& nm = layers[(size_t)l].name;
                    bool hit = nm.size() == 3 &&
                               (nm[0] == 's' || nm[0] == 'S') &&
                               (nm[1] == 'e' || nm[1] == 'E') &&
                               (nm[2] == 't' || nm[2] == 'T');
                    if (!hit) {
                        std::string low;
                        low.reserve(nm.size());
                        for (char c : nm) low.push_back((char)std::tolower((unsigned char)c));
                        hit = low == "ground";
                    }
                    if (!hit) continue;
                }
                baseLayer = l;
                break;
            }
        }
    }
    if (!validTileLayer(itemsLayer) || itemsLayer == baseLayer) itemsLayer = -1;
    const int ms = std::max(16, std::min(maxSide, 512));
    const int mx = std::max(wTiles, hTiles);
    ow = std::max(1, (int)std::lround((double)wTiles * (double)ms / (double)mx));
    oh = std::max(1, (int)std::lround((double)hTiles * (double)ms / (double)mx));
    out.assign((size_t)ow * (size_t)oh, 0u);
    const bool hasAtlas = tsW > 0 && tsH > 0 && tsCols > 0 && tsRows > 0 && !atlas.empty();
    if (!hasAtlas || baseLayer < 0) return;
    std::unordered_map<uint32_t, uint32_t> avgCache;
    auto avgColor = [&](uint32_t id) -> uint32_t {
        if (id == 0) return 0u;
        auto it = avgCache.find(id);
        if (it != avgCache.end()) return it->second;
        uint32_t res = 0u;
        const uint32_t base = id & 0x1FFFFFFFu;
        if (base > 0) {
            const int li = (int)base - 1;
            const int row = li / tsCols, col = li % tsCols;
            if (row >= 0 && row < tsRows && col >= 0 && col < tsCols) {
                const int sx = tsMargin + col * (tileW + tsSpacing);
                const int sy = tsMargin + row * (tileH + tsSpacing);
                if (sx >= 0 && sy >= 0 && sx + tileW <= tsW && sy + tileH <= tsH) {
                    uint64_t sa = 0, sr = 0, sg = 0, sb = 0;
                    for (int yy = 0; yy < tileH; yy++) {
                        const uint32_t* rowp = &atlas[(size_t)(sy + yy) * (size_t)tsW + (size_t)sx];
                        for (int xx = 0; xx < tileW; xx++) {
                            const uint32_t p = rowp[xx];
                            const uint32_t a = (p >> 24) & 255u;
                            if (a < 8u) continue;
                            sr += (uint64_t)((p >> 16) & 255u) * a;
                            sg += (uint64_t)((p >> 8) & 255u) * a;
                            sb += (uint64_t)(p & 255u) * a;
                            sa += a;
                        }
                    }
                    if (sa > 0) {
                        res = 0xFF000000u | ((uint32_t)(sr / sa) << 16) |
                              ((uint32_t)(sg / sa) << 8) | (uint32_t)(sb / sa);
                    }
                }
            }
        }
        avgCache.emplace(id, res);
        return res;
    };
    for (int oy = 0; oy < oh; oy++) {
        const int ty = std::min(hTiles - 1, (int)(((int64_t)oy * hTiles) / oh));
        for (int ox = 0; ox < ow; ox++) {
            const int tx = std::min(wTiles - 1, (int)(((int64_t)ox * wTiles) / ow));
            uint32_t dst = avgColor(get(baseLayer, tx, ty));
            if (itemsLayer >= 0) {
                const uint32_t c2 = avgColor(get(itemsLayer, tx, ty));
                if ((c2 >> 24) != 0u) {
                    if ((dst >> 24) == 0u) {
                        dst = c2;
                    } else {
                        const int a = 140;
                        const int dr = (int)((dst >> 16) & 255u), dg = (int)((dst >> 8) & 255u),
                                  db = (int)(dst & 255u);
                        const int sr = (int)((c2 >> 16) & 255u), sg = (int)((c2 >> 8) & 255u),
                                  sb = (int)(c2 & 255u);
                        const int rr = (sr * a + dr * (255 - a)) / 255;
                        const int gg = (sg * a + dg * (255 - a)) / 255;
                        const int bb = (sb * a + db * (255 - a)) / 255;
                        dst = 0xFF000000u | ((uint32_t)rr << 16) | ((uint32_t)gg << 8) | (uint32_t)bb;
                    }
                }
            }
            out[(size_t)oy * (size_t)ow + (size_t)ox] = dst;
        }
    }
}

bool MapDoc::findTilesInLayer(int layer, const std::vector<uint32_t>& ids,
                              std::vector<int32_t>& out) const {
    out.clear();
    if (layer < 0 || layer >= layerCount) return false;
    out.push_back(0);
    if (ids.empty() || wTiles <= 0 || hTiles <= 0) return true;
    std::unordered_set<uint32_t> want;
    for (uint32_t id : ids) {
        if (id) want.insert(id);
    }
    if (want.empty()) return true;
    const Layer& lay = layers[(size_t)layer];
    int count = 0;
    for (const auto& kv : lay.chunks) {
        const int cx = (int)(uint32_t)(kv.first & 0xFFFFFFFFu);
        const int cy = (int)(uint32_t)(kv.first >> 32);
        const auto& src = kv.second;
        for (int ty = 0; ty < CHUNK; ty++) {
            const int gy = cy * CHUNK + ty;
            if (gy < 0 || gy >= hTiles) continue;
            for (int tx = 0; tx < CHUNK; tx++) {
                const int gx = cx * CHUNK + tx;
                if (gx < 0 || gx >= wTiles) continue;
                const uint32_t id = src[(size_t)ty * CHUNK + tx];
                if (!id || !want.count(id)) continue;
                out.push_back(gx);
                out.push_back(gy);
                out.push_back((int32_t)id);
                count++;
            }
        }
    }
    out[0] = count;
    return true;
}

void MapDoc::addLayer(int type, const std::string& name) {
    if (layerCount >= 32) return;
    const int oldActive = activeLayer;
    Layer l;
    l.type = type;
    l.name = name.empty() ? ("图层 " + std::to_string(layerCount + 1)) : name;
    const int at = std::max(0, std::min(activeLayer + 1, layerCount));
    layers.insert(layers.begin() + at, std::move(l));
    layerCount = (int)layers.size();
    activeLayer = std::min(layerCount - 1, at);
    rev++;
    UndoStep st;
    st.kind = UK_LAYER_ADD;
    st.layer = at;
    st.layerSnap = std::make_shared<Layer>(layers[(size_t)at]);
    st.activeOld = oldActive;
    st.activeNew = activeLayer;
    st.bytes = sizeof(UndoStep) + layerBytes(*st.layerSnap) + 32;
    pushUndo(std::move(st));
}

bool MapDoc::removeLayer(int idx) {
    if (layerCount <= 1 || idx < 0 || idx >= layerCount) return false;
    const int oldActive = activeLayer;
    UndoStep st;
    st.kind = UK_LAYER_REMOVE;
    st.layer = idx;
    st.layerSnap = std::make_shared<Layer>(layers[(size_t)idx]);
    st.activeOld = oldActive;
    // 删层时把该层所有 chunk 从脏集合里去掉
    for (const auto& kv : layers[(size_t)idx].chunks) {
        const int cx = (int)(uint32_t)(kv.first & 0xFFFFFFFFu);
        const int cy = (int)(uint32_t)(kv.first >> 32);
        dirtyChunks.erase(layerChunkKey(idx, cx, cy));
    }
    layers.erase(layers.begin() + idx);
    layerCount = (int)layers.size();
    // 重排脏集合里的层号
    std::unordered_set<uint64_t> nd;
    for (uint64_t k : dirtyChunks) {
        const int l = (int)(k >> 48);
        if (l == idx) continue;
        const int nl = l > idx ? l - 1 : l;
        nd.insert(layerChunkKey(nl, (int)(uint32_t)(k & 0xFFFFFFu),
                                (int)(uint32_t)((k >> 24) & 0xFFFFu)));
    }
    dirtyChunks.swap(nd);
    activeLayer = std::max(0, std::min(activeLayer, layerCount - 1));
    st.activeNew = activeLayer;
    st.bytes = sizeof(UndoStep) + layerBytes(*st.layerSnap) + 32;
    pushUndo(std::move(st));
    rev++;
    return true;
}

bool MapDoc::moveLayer(int from, int to) {
    if (layerCount < 2 || from < 0 || from >= layerCount || to < 0 || to >= layerCount)
        return false;
    if (from == to) return false;
    const int oldActive = activeLayer;
    Layer l = std::move(layers[(size_t)from]);
    layers.erase(layers.begin() + from);
    layers.insert(layers.begin() + to, std::move(l));
    dirtyChunks.clear();   // 层号整体变化, 让渲染器全量重建
    for (int i = 0; i < layerCount; i++)
        for (const auto& kv : layers[(size_t)i].chunks) {
            const int cx = (int)(uint32_t)(kv.first & 0xFFFFFFFFu);
            const int cy = (int)(uint32_t)(kv.first >> 32);
            dirtyChunks.insert(layerChunkKey(i, cx, cy));
        }
    if (activeLayer == from) activeLayer = to;
    else if (from < activeLayer && to >= activeLayer) activeLayer--;
    else if (from > activeLayer && to <= activeLayer) activeLayer++;
    rev++;
    UndoStep st;
    st.kind = UK_LAYER_MOVE;
    st.layer = from;
    st.a = from; st.b = to;
    st.activeOld = oldActive; st.activeNew = activeLayer;
    st.bytes = sizeof(UndoStep) + 32;
    pushUndo(std::move(st));
    return true;
}

void MapDoc::setLayerName(int idx, const std::string& name) {
    if (idx < 0 || idx >= layerCount) return;
    const std::string nv = name.substr(0, 64);
    if (layers[(size_t)idx].name == nv) return;
    UndoStep st;
    st.kind = UK_LAYER_NAME; st.layer = idx;
    st.sOld = layers[(size_t)idx].name; st.sNew = nv;
    st.bytes = sizeof(UndoStep) + st.sOld.capacity() + st.sNew.capacity() + 16;
    layers[(size_t)idx].name = nv;
    rev++;
    pushUndo(std::move(st));
}

void MapDoc::setLayerOpacity(int idx, float opacity, bool record) {
    if (idx < 0 || idx >= layerCount) return;
    const float nv = std::max(0.f, std::min(1.f, opacity));
    const float ov = layers[(size_t)idx].opacity;
    if (std::fabs(nv - ov) < 0.0005f) return;
    layers[(size_t)idx].opacity = nv;
    rev++;
    if (record) {
        UndoStep st; st.kind = UK_LAYER_OPACITY; st.layer = idx;
        st.fOld = ov; st.fNew = nv; st.bytes = sizeof(UndoStep) + 16;
        pushUndo(std::move(st));
    }
}

void MapDoc::recordLayerOpacity(int idx, float oldOp, float newOp) {
    if (idx < 0 || idx >= layerCount) return;
    UndoStep st; st.kind = UK_LAYER_OPACITY; st.layer = idx;
    st.fOld = std::max(0.f, std::min(1.f, oldOp));
    st.fNew = std::max(0.f, std::min(1.f, newOp));
    st.bytes = sizeof(UndoStep) + 16;
    pushUndo(std::move(st));
}

void MapDoc::setLayerVisible(int idx, bool visible) {
    if (idx < 0 || idx >= layerCount) return;
    if (layers[(size_t)idx].visible == visible) return;
    UndoStep st; st.kind = UK_LAYER_VISIBLE; st.layer = idx;
    st.oldFlag = layers[(size_t)idx].visible; st.newFlag = visible;
    st.bytes = sizeof(UndoStep) + 16;
    layers[(size_t)idx].visible = visible;
    rev++;
    pushUndo(std::move(st));
}

void MapDoc::setLayerLocked(int idx, bool locked) {
    if (idx < 0 || idx >= layerCount) return;
    if (layers[(size_t)idx].locked == locked) return;
    UndoStep st; st.kind = UK_LAYER_LOCKED; st.layer = idx;
    st.oldFlag = layers[(size_t)idx].locked; st.newFlag = locked;
    st.bytes = sizeof(UndoStep) + 16;
    layers[(size_t)idx].locked = locked;
    rev++;
    pushUndo(std::move(st));
}

int MapDoc::addObject(int layer, int x, int y, int w, int h,
                      const std::string& name, const std::string& type,
                      const std::string& props) {
    if (layer < 0 || layer >= layerCount) return 0;
    if (layers[(size_t)layer].type != 1) return 0;
    MapObject o;
    o.id = nextObjectId++;
    o.x = x; o.y = y;
    o.w = std::max(100, w); o.h = std::max(100, h);
    o.name = name.substr(0, 64);
    o.type = type.substr(0, 64);
    o.props = props.substr(0, 4096);
    layers[(size_t)layer].objects.push_back(std::move(o));
    rev++;
    return layers[(size_t)layer].objects.back().id;
}

bool MapDoc::updateObject(int layer, const MapObject& obj) {
    MapObject* p = findObjectForWrite(layer, obj.id);
    if (!p) return false;
    UndoStep st;
    st.kind = UK_OBJ_UPDATE; st.layer = layer; st.a = obj.id;
    st.objOld = *p; st.hasOldObj = true;
    st.objNew = obj; st.hasNewObj = true;
    st.bytes = sizeof(UndoStep) + st.objOld.name.capacity() + st.objOld.type.capacity() +
               st.objOld.props.capacity() + st.objNew.name.capacity() +
               st.objNew.type.capacity() + st.objNew.props.capacity() + 32;
    p->x = obj.x; p->y = obj.y;
    p->w = std::max(100, obj.w); p->h = std::max(100, obj.h);
    p->name = obj.name.substr(0, 64);
    p->type = obj.type.substr(0, 64);
    p->props = obj.props.substr(0, 4096);
    rev++;
    pushUndo(std::move(st));
    return true;
}

bool MapDoc::removeObject(int layer, int id) {
    if (layer < 0 || layer >= layerCount) return false;
    auto& v = layers[(size_t)layer].objects;
    for (size_t i = 0; i < v.size(); i++) {
        if (v[i].id == id) {
            UndoStep st;
            st.kind = UK_OBJ_REMOVE; st.layer = layer; st.a = (int)i;
            st.objOld = v[i]; st.hasOldObj = true;
            st.bytes = sizeof(UndoStep) + st.objOld.name.capacity() +
                       st.objOld.type.capacity() + st.objOld.props.capacity() + 32;
            v.erase(v.begin() + (long)i);
            rev++;
            pushUndo(std::move(st));
            return true;
        }
    }
    return false;
}

bool MapDoc::removeObjectSilent(int layer, int id) {
    if (layer < 0 || layer >= layerCount) return false;
    auto& v = layers[(size_t)layer].objects;
    for (size_t i = 0; i < v.size(); i++) {
        if (v[i].id == id) {
            v.erase(v.begin() + (long)i);
            rev++;
            return true;
        }
    }
    return false;
}

void MapDoc::recordObjectAdd(int layer, int id) {
    if (layer < 0 || layer >= layerCount) return;
    auto& v = layers[(size_t)layer].objects;
    for (size_t i = 0; i < v.size(); i++) {
        if (v[i].id == id) {
            UndoStep st;
            st.kind = UK_OBJ_ADD; st.layer = layer; st.a = (int)i;
            st.objNew = v[i]; st.hasNewObj = true;
            st.bytes = sizeof(UndoStep) + st.objNew.name.capacity() +
                       st.objNew.type.capacity() + st.objNew.props.capacity() + 32;
            pushUndo(std::move(st));
            return;
        }
    }
}

void MapDoc::recordObjectUpdate(int layer, const MapObject& oldObj, const MapObject& newObj) {
    UndoStep st;
    st.kind = UK_OBJ_UPDATE; st.layer = layer; st.a = oldObj.id;
    st.objOld = oldObj; st.hasOldObj = true;
    st.objNew = newObj; st.hasNewObj = true;
    st.bytes = sizeof(UndoStep) + oldObj.name.capacity() + oldObj.type.capacity() +
               oldObj.props.capacity() + newObj.name.capacity() + newObj.type.capacity() +
               newObj.props.capacity() + 32;
    pushUndo(std::move(st));
}

const MapDoc::MapObject* MapDoc::findObject(int layer, int id) const {
    if (layer < 0 || layer >= layerCount) return nullptr;
    for (const auto& o : layers[(size_t)layer].objects)
        if (o.id == id) return &o;
    return nullptr;
}

MapDoc::MapObject* MapDoc::findObjectForWrite(int layer, int id) {
    if (layer < 0 || layer >= layerCount) return nullptr;
    for (auto& o : layers[(size_t)layer].objects)
        if (o.id == id) return &o;
    return nullptr;
}

const MapDoc::TileProp* MapDoc::tileProp(uint32_t id) const {
    auto it = tileProps.find(id);
    return it == tileProps.end() ? nullptr : &it->second;
}

void MapDoc::setTileProp(uint32_t id, const TileProp& prop) {
    if (!id) return;
    TileProp p = prop;
    p.name = p.name.substr(0, 64);
    p.tags = p.tags.substr(0, 256);
    UndoStep st;
    st.kind = UK_PROP_SET; st.a = (int)id;
    auto it = tileProps.find(id);
    st.hasOldProp = it != tileProps.end();
    if (st.hasOldProp) st.propOld = it->second;
    st.hasNewProp = true; st.propNew = p;
    st.bytes = sizeof(UndoStep) + p.name.capacity() + p.tags.capacity() +
               st.propOld.name.capacity() + st.propOld.tags.capacity() + 32;
    tileProps[id] = std::move(p);
    rev++;
    pushUndo(std::move(st));
}

void MapDoc::removeTileProp(uint32_t id) {
    auto it = tileProps.find(id);
    if (it == tileProps.end()) return;
    UndoStep st;
    st.kind = UK_PROP_REMOVE; st.a = (int)id;
    st.propOld = it->second; st.hasOldProp = true;
    st.bytes = sizeof(UndoStep) + st.propOld.name.capacity() + st.propOld.tags.capacity() + 32;
    tileProps.erase(it);
    rev++;
    pushUndo(std::move(st));
}

void MapDoc::setTileset(int w, int h, int cols, int rows, int margin, int spacing,
                        const uint32_t* argb, size_t argbLen,
                        const uint8_t* png, size_t pngLen) {
    tsW = std::max(0, std::min(w, 16384));
    tsH = std::max(0, std::min(h, 16384));
    tsCols = std::max(0, std::min(cols, 4096));
    tsRows = std::max(0, std::min(rows, 4096));
    tsMargin = std::max(0, std::min(margin, 4096));
    tsSpacing = std::max(0, std::min(spacing, 4096));
    atlas.clear();
    if (argb && argbLen > 0) atlas.assign(argb, argb + argbLen);
    atlasPng.clear();
    if (png && pngLen > 0) atlasPng.assign(png, png + pngLen);
    atlasRev++;
}

size_t MapDoc::tileCount() const {
    size_t n = 0;
    for (const auto& l : layers)
        for (const auto& kv : l.chunks)
            for (uint32_t v : kv.second)
                if (v) n++;
    return n;
}

static bool writeAll(int fd, const void* data, size_t n) {
    const uint8_t* p = (const uint8_t*)data;
    while (n > 0) {
        const ssize_t w = ::write(fd, p, n);
        if (w <= 0) return false;
        p += (size_t)w;
        n -= (size_t)w;
    }
    return true;
}

static void fsyncPath(const std::string& path) {
    int fd = ::open(path.c_str(), O_RDONLY);
    if (fd >= 0) {
        ::fsync(fd);
        ::close(fd);
    }
}

bool MapDoc::save(const std::string& path) const {
    if (path.empty()) return false;
    // payload
    std::vector<uint8_t> b;
    b.reserve(64 + atlasPng.size() + 1024);
    putU32(b, (uint32_t)wTiles);
    putU32(b, (uint32_t)hTiles);
    putU32(b, (uint32_t)tileW);
    putU32(b, (uint32_t)tileH);
    putU32(b, (uint32_t)layerCount);
    putU32(b, (uint32_t)activeLayer);
    putU32(b, (uint32_t)tsW);
    putU32(b, (uint32_t)tsH);
    putU32(b, (uint32_t)tsCols);
    putU32(b, (uint32_t)tsRows);
    putU32(b, (uint32_t)tsMargin);
    putU32(b, (uint32_t)tsSpacing);
    putU32(b, (uint32_t)atlasPng.size());
    b.insert(b.end(), atlasPng.begin(), atlasPng.end());
    for (int l = 0; l < layerCount; l++) {
        const Layer& lay = layers[(size_t)l];
        b.push_back(lay.visible ? 1 : 0);
        b.push_back(lay.locked ? 1 : 0);
        b.push_back(0);
        b.push_back(0);
        putU32(b, (uint32_t)std::lround(std::max(0.f, std::min(1.f, lay.opacity)) * 1000.f));
        putU32(b, (uint32_t)lay.chunks.size());
        for (const auto& kv : lay.chunks) {
            putI32(b, (int32_t)(uint32_t)(kv.first & 0xFFFFFFFFu));          // cx
            putI32(b, (int32_t)(uint32_t)((kv.first >> 32) & 0xFFFFFFFFu)); // cy
            const std::vector<uint32_t>& tiles = kv.second;
            for (int i = 0; i < CHUNK_TILES; i++)
                putU32(b, i < (int)tiles.size() ? tiles[(size_t)i] : 0u);
        }
    }
    // 扩展块: 图层名/类型/触发器对象 + 瓦片属性
    putU32(b, EPM_EXT_MAGIC);
    putU32(b, (uint32_t)layerCount);
    for (int l = 0; l < layerCount; l++) {
        const Layer& lay = layers[(size_t)l];
        putStr(b, lay.name);
        putU32(b, (uint32_t)lay.type);
        putU32(b, (uint32_t)lay.objects.size());
        for (const auto& o : lay.objects) {
            putI32(b, o.id);
            putI32(b, o.x); putI32(b, o.y); putI32(b, o.w); putI32(b, o.h);
            putStr(b, o.name); putStr(b, o.type); putStr(b, o.props);
        }
    }
    putU32(b, (uint32_t)tileProps.size());
    for (const auto& kv : tileProps) {
        putU32(b, kv.first);
        putI32(b, kv.second.flags);
        putStr(b, kv.second.name);
        putStr(b, kv.second.tags);
    }
    // 尾部 rev(供 .hist 校验; 旧版读取会忽略这段)
    putU32(b, EPM_REV_MAGIC);
    putU32(b, (uint32_t)(rev & 0xFFFFFFFFu));
    putU32(b, (uint32_t)((rev >> 32) & 0xFFFFFFFFu));

    uLongf csz = compressBound((uLong)b.size());
    std::vector<uint8_t> comp((size_t)csz);
    if (compress2(comp.data(), &csz, b.data(), (uLong)b.size(), 1) != Z_OK) return false;
    comp.resize((size_t)csz);

    const std::string tmp = path + ".tmp";
    const std::string bak = path + ".bak";
    int fd = ::open(tmp.c_str(), O_WRONLY | O_CREAT | O_TRUNC, 0644);
    if (fd < 0) return false;
    uint8_t hdr[16];
    const uint32_t rawLen = (uint32_t)b.size();
    const uint32_t clen = (uint32_t)comp.size();
    hdr[0] = (uint8_t)(EPM_MAGIC & 255); hdr[1] = (uint8_t)((EPM_MAGIC >> 8) & 255);
    hdr[2] = (uint8_t)((EPM_MAGIC >> 16) & 255); hdr[3] = (uint8_t)((EPM_MAGIC >> 24) & 255);
    for (int i = 0; i < 4; i++) {
        hdr[4 + i] = (uint8_t)((EPM_VERSION >> (8 * i)) & 255);
        hdr[8 + i] = (uint8_t)((rawLen >> (8 * i)) & 255);
        hdr[12 + i] = (uint8_t)((clen >> (8 * i)) & 255);
    }
    bool ok = writeAll(fd, hdr, sizeof(hdr));
    if (ok && clen > 0) ok = writeAll(fd, comp.data(), (size_t)clen);
    if (ok) ok = ::fsync(fd) == 0;
    ::close(fd);
    if (!ok) {
        ::unlink(tmp.c_str());
        return false;
    }
    // 旧文件留 .bak
    ::rename(path.c_str(), bak.c_str());
    if (::rename(tmp.c_str(), path.c_str()) != 0) return false;
    fsyncPath(path);
    // 目录 fsync
    const size_t slash = path.find_last_of('/');
    if (slash != std::string::npos) fsyncPath(path.substr(0, slash));
    return true;
}

static bool readWhole(const std::string& path, std::vector<uint8_t>& out) {
    int fd = ::open(path.c_str(), O_RDONLY);
    if (fd < 0) return false;
    struct stat st{};
    if (::fstat(fd, &st) != 0 || st.st_size <= 0 || st.st_size > 512ll * 1024ll * 1024ll) {
        ::close(fd);
        return false;
    }
    out.resize((size_t)st.st_size);
    size_t off = 0;
    while (off < out.size()) {
        ssize_t n = ::read(fd, out.data() + off, out.size() - off);
        if (n <= 0) break;
        off += (size_t)n;
    }
    ::close(fd);
    return off == out.size();
}

bool MapDoc::load(const std::string& path) {
    if (path.empty()) return false;
    std::vector<uint8_t> file;
    if (!readWhole(path, file)) {
        if (!readWhole(path + ".bak", file)) return false;
    }
    if (file.size() < 16) return false;
    if (getU32(file.data()) != EPM_MAGIC) {
        // primary 坏了再试 .bak
        if (readWhole(path + ".bak", file) && file.size() >= 16 &&
            getU32(file.data()) == EPM_MAGIC) {
            // ok
        } else {
            return false;
        }
    }
    if (getU32(file.data() + 4) != EPM_VERSION) return false;
    const uint32_t rawLen = getU32(file.data() + 8);
    const uint32_t clen = getU32(file.data() + 12);
    if (rawLen == 0 || rawLen > 512u * 1024u * 1024u) return false;
    if (clen == 0 || (size_t)clen + 16u > file.size()) return false;
    std::vector<uint8_t> raw(rawLen);
    uLongf dn = rawLen;
    if (uncompress(raw.data(), &dn, file.data() + 16, clen) != Z_OK || dn != rawLen)
        return false;

    MapDoc t;
    size_t p = 0;
    auto need = [&](size_t n) { return p + n <= raw.size(); };
    if (!need(7 * 4)) return false;
    t.wTiles = (int)getU32(raw.data() + p); p += 4;
    t.hTiles = (int)getU32(raw.data() + p); p += 4;
    t.tileW = (int)getU32(raw.data() + p); p += 4;
    t.tileH = (int)getU32(raw.data() + p); p += 4;
    t.layerCount = (int)getU32(raw.data() + p); p += 4;
    t.activeLayer = (int)getU32(raw.data() + p); p += 4;
    if (t.wTiles <= 0 || t.hTiles <= 0 || t.wTiles > 16384 || t.hTiles > 16384) return false;
    if (t.tileW <= 0 || t.tileH <= 0 || t.tileW > 256 || t.tileH > 256) return false;
    if (t.layerCount <= 0 || t.layerCount > 32) return false;
    if (!need(6 * 4)) return false;
    t.tsW = (int)getU32(raw.data() + p); p += 4;
    t.tsH = (int)getU32(raw.data() + p); p += 4;
    t.tsCols = (int)getU32(raw.data() + p); p += 4;
    t.tsRows = (int)getU32(raw.data() + p); p += 4;
    t.tsMargin = (int)getU32(raw.data() + p); p += 4;
    t.tsSpacing = (int)getU32(raw.data() + p); p += 4;
    if (!need(4)) return false;
    const uint32_t pngLen = getU32(raw.data() + p); p += 4;
    if (!need(pngLen)) return false;
    t.atlasPng.assign(raw.begin() + (long)p, raw.begin() + (long)(p + pngLen));
    p += pngLen;
    t.layers.resize((size_t)t.layerCount);
    for (int l = 0; l < t.layerCount; l++) {
        if (!need(8)) return false;
        Layer& lay = t.layers[(size_t)l];
        lay.visible = raw[p] != 0;
        lay.locked = raw[p + 1] != 0;
        p += 4;
        const uint32_t op = getU32(raw.data() + p); p += 4;
        lay.opacity = std::max(0.f, std::min(1.f, (float)op / 1000.f));
        if (!need(4)) return false;
        const uint32_t nch = getU32(raw.data() + p); p += 4;
        if (nch > (uint32_t)((t.wTiles + CHUNK - 1) / CHUNK) *
                      (uint32_t)((t.hTiles + CHUNK - 1) / CHUNK)) return false;
        for (uint32_t ci = 0; ci < nch; ci++) {
            if (!need(8 + CHUNK_TILES * 4)) return false;
            const int cx = getI32(raw.data() + p); p += 4;
            const int cy = getI32(raw.data() + p); p += 4;
            std::vector<uint32_t> tiles(CHUNK_TILES);
            for (int i = 0; i < CHUNK_TILES; i++) {
                tiles[(size_t)i] = getU32(raw.data() + p); p += 4;
            }
            lay.chunks[chunkKey(cx, cy)] = std::move(tiles);
        }
    }
    // 扩展块(可缺省: 旧 EPM1 没有)
    if (need(8) && getU32(raw.data() + p) == EPM_EXT_MAGIC) {
        p += 4;
        const uint32_t lc = getU32(raw.data() + p); p += 4;
        if (lc == (uint32_t)t.layerCount) {
            for (uint32_t l = 0; l < lc; l++) {
                Layer& lay = t.layers[(size_t)l];
                const std::string nm = getStr(raw.data(), raw.size(), p);
                if (!need(8)) break;
                if (!nm.empty()) lay.name = nm;
                lay.type = (int)getU32(raw.data() + p); p += 4;
                const uint32_t oc = getU32(raw.data() + p); p += 4;
                if (oc > 100000) break;
                for (uint32_t oi = 0; oi < oc; oi++) {
                    if (!need(24)) break;
                    MapObject o;
                    o.id = getI32(raw.data() + p); p += 4;
                    o.x = getI32(raw.data() + p); p += 4;
                    o.y = getI32(raw.data() + p); p += 4;
                    o.w = getI32(raw.data() + p); p += 4;
                    o.h = getI32(raw.data() + p); p += 4;
                    o.name = getStr(raw.data(), raw.size(), p);
                    o.type = getStr(raw.data(), raw.size(), p);
                    o.props = getStr(raw.data(), raw.size(), p);
                    lay.objects.push_back(std::move(o));
                }
            }
            if (need(4)) {
                const uint32_t tp = getU32(raw.data() + p); p += 4;
                if (tp <= 100000) {
                    for (uint32_t i = 0; i < tp && need(12); i++) {
                        const uint32_t id = getU32(raw.data() + p); p += 4;
                        TileProp prop;
                        prop.flags = getI32(raw.data() + p); p += 4;
                        prop.name = getStr(raw.data(), raw.size(), p);
                        prop.tags = getStr(raw.data(), raw.size(), p);
                        if (id) t.tileProps[id] = std::move(prop);
                    }
                }
            }
        }
    }
    uint64_t savedRev = 0;
    bool hasSavedRev = false;
    if (need(12) && getU32(raw.data() + p) == EPM_REV_MAGIC) {
        p += 4;
        savedRev = (uint64_t)getU32(raw.data() + p);
        p += 4;
        savedRev |= ((uint64_t)getU32(raw.data() + p) << 32);
        p += 4;
        hasSavedRev = savedRev > 0;
    }
    for (int l = 0; l < t.layerCount; l++) {
        Layer& lay = t.layers[(size_t)l];
        if (lay.name.empty()) lay.name = "图层 " + std::to_string(l + 1);
        int mx = 1;
        for (const auto& o : lay.objects) mx = std::max(mx, o.id + 1);
        t.nextObjectId = std::max(t.nextObjectId, mx);
    }
    t.atlasRev = atlasRev + 1;
    t.rev = hasSavedRev ? savedRev : (rev + 1);
    t.activeLayer = std::max(0, std::min(t.activeLayer, t.layerCount - 1));
    t.dirtyChunks.clear();
    for (int l = 0; l < t.layerCount; l++)
        for (const auto& kv : t.layers[(size_t)l].chunks) {
            const int cx = (int)(uint32_t)(kv.first & 0xFFFFFFFFu);
            const int cy = (int)(uint32_t)((kv.first >> 32) & 0xFFFFFFFFu);
            t.dirtyChunks.insert(layerChunkKey(l, cx, cy));
        }
    *this = std::move(t);
    return true;
}

// ── 撤销/重做历史落盘 ─────────────────────────────────────────────
// 只持久化瓦片笔画步(kind 0); 含图层结构/对象/属性的历史无法安全重建, 直接不落盘。
// 文件头带 rev: 只有与当前 .emap 的 rev 完全一致才恢复, 避免把过期历史套到新画布。
bool MapDoc::saveHistory(const std::string& path) const {
    if (path.empty() || undo_.empty()) return false;
    const size_t stepHead = 9;   // kind + layer + count
    const size_t recSize = 16;   // index + oldId + newId + layer(v2)
    size_t budget = HIST_MAX_BYTES;
    std::vector<const UndoStep*> redoKeep, undoKeep;
    size_t redoBytes = 0;
    for (int i = (int)redo_.size() - 1; i >= 0; i--) {
        if (redo_[(size_t)i].kind != UK_TILES || redo_[(size_t)i].changes.empty()) break;
        if (redo_[(size_t)i].layer == SCRATCH_LAYER) continue;
        const size_t sz = stepHead + redo_[(size_t)i].changes.size() * recSize;
        if (redoBytes + sz > budget / 2) break;
        redoBytes += sz;
        redoKeep.push_back(&redo_[(size_t)i]);
    }
    std::reverse(redoKeep.begin(), redoKeep.end());
    budget -= redoBytes;
    for (int i = (int)undo_.size() - 1; i >= 0; i--) {
        if (undo_[(size_t)i].kind != UK_TILES || undo_[(size_t)i].changes.empty()) break;
        if (undo_[(size_t)i].layer == SCRATCH_LAYER) continue;
        const size_t sz = stepHead + undo_[(size_t)i].changes.size() * recSize;
        if (sz > budget) break;
        budget -= sz;
        undoKeep.push_back(&undo_[(size_t)i]);
    }
    std::reverse(undoKeep.begin(), undoKeep.end());
    if (undoKeep.empty() && redoKeep.empty()) return false;

    std::vector<uint8_t> b;
    b.reserve(HIST_MAX_BYTES / 4);
    putU32(b, HIST_MAGIC);
    putU32(b, HIST_VERSION);
    putU32(b, (uint32_t)(rev & 0xFFFFFFFFu));
    putU32(b, (uint32_t)((rev >> 32) & 0xFFFFFFFFu));
    putU32(b, (uint32_t)undoKeep.size());
    putU32(b, (uint32_t)redoKeep.size());
    auto putStep = [&](const UndoStep& st) {
        b.push_back((uint8_t)UK_TILES);
        putU32(b, (uint32_t)st.layer);
        putU32(b, (uint32_t)st.changes.size());
        const bool multi = st.changeLayers.size() == st.changes.size();
        for (size_t k = 0; k < st.changes.size(); k++) {
            const auto& ch = st.changes[k];
            putU32(b, ch.index);
            putU32(b, ch.oldId);
            putU32(b, ch.newId);
            putU32(b, (uint32_t)(multi ? st.changeLayers[k] : st.layer));
        }
    };
    for (const UndoStep* st : undoKeep) putStep(*st);
    for (const UndoStep* st : redoKeep) putStep(*st);

    const std::string tmp = path + ".tmp";
    int fd = ::open(tmp.c_str(), O_WRONLY | O_CREAT | O_TRUNC, 0644);
    if (fd < 0) return false;
    bool ok = writeAll(fd, b.data(), b.size());
    if (ok) ok = ::fsync(fd) == 0;
    ::close(fd);
    if (!ok) {
        ::unlink(tmp.c_str());
        return false;
    }
    if (::rename(tmp.c_str(), path.c_str()) != 0) {
        ::unlink(tmp.c_str());
        return false;
    }
    fsyncPath(path);
    return true;
}

int MapDoc::loadHistory(const std::string& path) {
    std::vector<uint8_t> f;
    if (!readWhole(path, f)) return 0;
    if (f.size() < 24) return 0;
    const uint32_t ver = getU32(f.data() + 4);
    if (getU32(f.data()) != HIST_MAGIC || (ver != 1u && ver != HIST_VERSION)) return 0;
    const uint64_t hrev = (uint64_t)getU32(f.data() + 8) |
                          ((uint64_t)getU32(f.data() + 12) << 32);
    if (hrev != rev) return 0;   // 过期/不对应同一地图状态
    const uint32_t undoN = getU32(f.data() + 16);
    const uint32_t redoN = getU32(f.data() + 20);
    if (undoN > 200000u || redoN > 200000u) return 0;
    const size_t cellN = (size_t)wTiles * (size_t)hTiles;
    const size_t recSize = ver >= 2u ? 16 : 12;
    size_t p = 24;
    std::vector<UndoStep> undoNew, redoNew;
    undoNew.reserve(undoN);
    redoNew.reserve(redoN);
    auto readSteps = [&](std::vector<UndoStep>& out, uint32_t count) -> bool {
        for (uint32_t i = 0; i < count; i++) {
            if (p + 9 > f.size()) return false;
            const int kind = f[p]; p++;
            const int layer = (int)getU32(f.data() + p); p += 4;
            const uint32_t cn = getU32(f.data() + p); p += 4;
            if (kind != UK_TILES || cn == 0 || cn > cellN) return false;
            if (layer < 0 || layer >= layerCount) return false;
            if (p + (size_t)cn * recSize > f.size()) return false;
            UndoStep st;
            st.kind = UK_TILES;
            st.layer = layer;
            st.changes.resize(cn);
            bool anyOtherLayer = false;
            if (recSize == 16) st.changeLayers.resize(cn);
            for (uint32_t k = 0; k < cn; k++) {
                st.changes[k].index = getU32(f.data() + p); p += 4;
                st.changes[k].oldId = getU32(f.data() + p); p += 4;
                st.changes[k].newId = getU32(f.data() + p); p += 4;
                if (st.changes[k].index >= cellN) return false;
                if (recSize == 16) {
                    const int cl = (int)getU32(f.data() + p); p += 4;
                    if (cl < 0 || cl >= layerCount) return false;
                    st.changeLayers[k] = cl;
                    if (cl != layer) anyOtherLayer = true;
                }
            }
            if (!anyOtherLayer) st.changeLayers.clear();
            st.bytes = st.changes.size() * sizeof(Change) + st.changeLayers.size() * sizeof(int) + 24;
            out.push_back(std::move(st));
        }
        return true;
    };
    if (!readSteps(undoNew, undoN) || !readSteps(redoNew, redoN)) return 0;
    undo_ = std::move(undoNew);
    redo_ = std::move(redoNew);
    undoBytes_ = 0;
    for (const auto& st : undo_) undoBytes_ += st.bytes;
    return (int)(undo_.size() + redo_.size());
}


// ---- 导出为自包含 TMX(模板/分享用) ----
static void tmxB64Append(std::string& out, const uint8_t* data, size_t n) {
    static const char* tbl = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    out.reserve(out.size() + ((n + 2) / 3) * 4);
    size_t i = 0;
    for (; i + 2 < n; i += 3) {
        const uint32_t v = ((uint32_t)data[i] << 16) | ((uint32_t)data[i + 1] << 8) | data[i + 2];
        out.push_back(tbl[(v >> 18) & 63]); out.push_back(tbl[(v >> 12) & 63]);
        out.push_back(tbl[(v >> 6) & 63]); out.push_back(tbl[v & 63]);
    }
    if (i + 1 == n) {
        const uint32_t v = (uint32_t)data[i] << 16;
        out.push_back(tbl[(v >> 18) & 63]); out.push_back(tbl[(v >> 12) & 63]);
        out.push_back('='); out.push_back('=');
    } else if (i + 2 == n) {
        const uint32_t v = ((uint32_t)data[i] << 16) | ((uint32_t)data[i + 1] << 8);
        out.push_back(tbl[(v >> 18) & 63]); out.push_back(tbl[(v >> 12) & 63]);
        out.push_back(tbl[(v >> 6) & 63]); out.push_back('=');
    }
}

static std::string tmxEscape(const std::string& in) {
    std::string o;
    o.reserve(in.size() + 8);
    for (char c : in) {
        switch (c) {
            case '&': o += "&amp;"; break;
            case '<': o += "&lt;"; break;
            case '>': o += "&gt;"; break;
            case '"': o += "&quot;"; break;
            case '\'': o += "&apos;"; break;
            default: o.push_back(c);
        }
    }
    return o;
}

bool MapDoc::exportTmx(const std::string& path) const {
    if (path.empty() || layerCount <= 0 || tsCols <= 0 || tsRows <= 0) return false;
    if (atlasPng.empty()) return false;
    std::string out;
    out.reserve(atlasPng.size() * 2 + (size_t)wTiles * hTiles * 3 + 4096);
    char head[512];
    snprintf(head, sizeof(head),
             "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
             "<map version=\"1.2\" orientation=\"orthogonal\" renderorder=\"right-down\" "
             "width=\"%d\" height=\"%d\" tilewidth=\"%d\" tileheight=\"%d\">\n",
             wTiles, hTiles, tileW, tileH);
    out += head;
    snprintf(head, sizeof(head),
             " <tileset firstgid=\"1\" name=\"atlas\" tilewidth=\"%d\" tileheight=\"%d\" "
             "columns=\"%d\" tilecount=\"%d\">\n"
             "  <properties><property name=\"embedded_png\">",
             tileW, tileH, tsCols, tsCols * tsRows);
    out += head;
    tmxB64Append(out, atlasPng.data(), atlasPng.size());
    out += "</property></properties>\n </tileset>\n";
    std::vector<uint8_t> raw((size_t)wTiles * hTiles * 4);
    std::vector<uint8_t> comp;
    for (int l = 0; l < layerCount; l++) {
        const Layer& lay = layers[(size_t)l];
        for (int y = 0; y < hTiles; y++) {
            for (int x = 0; x < wTiles; x++) {
                const uint32_t v = get(l, x, y);
                const size_t o = ((size_t)y * wTiles + x) * 4;
                raw[o] = (uint8_t)(v & 255);
                raw[o + 1] = (uint8_t)((v >> 8) & 255);
                raw[o + 2] = (uint8_t)((v >> 16) & 255);
                raw[o + 3] = (uint8_t)((v >> 24) & 255);
            }
        }
        uLongf csz = compressBound((uLong)raw.size());
        comp.resize((size_t)csz);
        if (compress2(comp.data(), &csz, raw.data(), (uLong)raw.size(), 1) != Z_OK) return false;
        char attr[512];
        snprintf(attr, sizeof(attr),
                 " <layer name=\"%s\" width=\"%d\" height=\"%d\" visible=\"%d\" opacity=\"%.3f\">\n"
                 "  <data encoding=\"base64\" compression=\"zlib\">",
                 tmxEscape(lay.name.empty() ? ("Layer" + std::to_string(l + 1)) : lay.name).c_str(),
                 wTiles, hTiles, lay.visible ? 1 : 0, (double)lay.opacity);
        out += attr;
        tmxB64Append(out, comp.data(), (size_t)csz);
        out += "</data>\n </layer>\n";
    }
    out += "</map>\n";
    const std::string tmp = path + ".tmp";
    FILE* f = fopen(tmp.c_str(), "wb");
    if (!f) return false;
    const bool wok = fwrite(out.data(), 1, out.size(), f) == out.size();
    fflush(f);
    fsync(fileno(f));
    fclose(f);
    if (!wok) { remove(tmp.c_str()); return false; }
    remove(path.c_str());
    return rename(tmp.c_str(), path.c_str()) == 0;
}

} // namespace endpix
