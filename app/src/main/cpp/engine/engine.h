#pragma once
#include <atomic>
#include <chrono>
#include <condition_variable>
#include <functional>
#include <algorithm>
#include <deque>
#include <map>
#include <memory>
#include <mutex>
#include <string>
#include <thread>
#include <vector>
#include <android/native_window.h>
#include "../canvas/canvas.h"
#include "../canvas/mip.h"
#include "../display/gl_display.h"
#include "../map/map_doc.h"
#include "../map/map_renderer.h"
#include "selection.h"
#include "png_export.h"

namespace endpix {

// 常驻合成线程池(脏区 tile 并行)
class ComposePool {
public:
    void start(int workers);
    void stop();
    // 并行执行 fn(i) i=0..n-1; n 小则直接在当前线程跑
    void run(int n, const std::function<void(int)>& fn);
private:
    void worker();
    std::vector<std::thread> th_;
    std::mutex mu_;
    std::condition_variable cv_;
    std::atomic<int> gen_{0}, done_{0}, next_{0};
    std::atomic<bool> quit_{false};
    const std::function<void(int)>* job_ = nullptr;
    int n_ = 0;
};

// M1 垂直切片: 输入 -> 画笔 -> 脏 tile 合成 -> AHB 直写 -> 单 draw。
class Engine {
public:
    bool start(ANativeWindow* win, int vw, int vh, int canvasW, int canvasH, int layers = 2);
    void stop();
    bool isRunning() const { return running_.load(); }
    void resize(int vw, int vh);
    void setInsets(int l, int t, int r, int b);   // 画布视口内缩(左右栏/上下栏)
    void touch(int action, float x, float y, int64_t timeMs = 0);  // 0=down 1=move 2=up 3=cancel; timeMs=MotionEvent.eventTime
    void zoom(float factor, float fx, float fy); // 双指缩放(以屏幕点为中心)
    void beginZoomGesture(float fx, float fy);
    void zoomGesture(float totalFactor, float fx, float fy);
    void endZoomGesture();
    void requestCancelFirstStroke();
    void requestCancelSelectionGesture() {
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({50, 0.0f, 0.0f, 0.0f});
    }   // 第二指确认双指: 撤销第一指刚画出的那笔(无 redo)
    void pan(float dx, float dy);                 // 双指平移(屏幕像素)
    void setStress(bool on) { stress_ = on; }
    void setMode(int m) { sel_.setMode(m); }
    void setPickMode(int n) {   // 取色器: 接下来 n 次点画布拾取可见色(1=普通, 2=两色混合)
        pickRemain_.store(n > 0 ? n : 0);
        pickMulti_.store(n > 1);
        pickMode_.store(n > 0);
    }
    void setEraseMode(bool on) { eraseMode_.store(on); } // 子菜单: 画笔当橡皮用
    void setFillTolerance(int t) { fillTol_.store(t); }  // 油漆桶容差 0..255
    void setShape(int type, bool filled) { shapeType_.store(type); shapeFill_.store(filled); }
    void setPerfectLine(bool on) { ppLine_.store(on); }
    void setLeafWidth(float w) { leafW_.store(w); }
    void setShapeRatio(bool on) { shapeRatio_.store(on); }
    void setShapeSize(float px) { shapePx_.store(px); }     // 图形线宽(屏幕px)
    // 测距模式(UI线程调用, 排队到渲染线程): 0=手指起点 1=固定起点
    void requestMeasureFixed(bool on);
    void requestMeasureCenterStart();      // 当前测距中心设为固定起点
    void requestMeasureSetStartPending();  // 下一次点画布设固定起点
    void requestPolyOp(int op);            // 多边形套索: 0撤销点 1重置点 2完成 3取消
    void requestCancelShapePreview() {     // 切标签/保存前丢弃未完成形状, 不把预览像素存进项目
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({79, 0.0f, 0.0f, 0.0f});
    }
    // 形状渐变(方形/圆形): 预览状态下换预设 / 应用 / 取消
    void requestGradPreset(int p) {
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({90, (float)p, 0.0f, 0.0f});
    }
    void requestGradApply() {
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({91, 0.0f, 0.0f, 0.0f});
    }
    void requestGradCancel() {
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({92, 0.0f, 0.0f, 0.0f});
    }
    // 渐变范围(5..100%, 过渡带占形状轴长的比例); 直接写原子量, 渲染线程每帧最多重画一次
    void setGradRange(int pct) { gradRangeA_.store(pct < 5 ? 5 : (pct > 100 ? 100 : pct)); }
    // 方形渐变角度(0..359°, 0=→ 90=↓ 180=← 270=↑); 圆形不用角度
    void setGradAngle(int deg) { gradAngleA_.store(((deg % 360) + 360) % 360); }
    // 透明位置(0..100%, 淡出起点沿渐变轴的位置): 0=实色端开始淡, 50=中间开始淡
    void setGradPos(int pct) { gradPosA_.store(pct < 0 ? 0 : (pct > 100 ? 100 : pct)); }
    // 按标签保存撤销/重做栈: 切标签前 park, 载入后 set, 关闭标签 drop
    void requestParkTabHistory() {
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({80, 0.0f, 0.0f, 0.0f});
    }
    void requestSetTabHistory(int id) {
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({81, (float)id, 0.0f, 0.0f});
    }
    void requestDropTabHistory(int id) {
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({82, (float)id, 0.0f, 0.0f});
    }
    // ---- 地图场景(独立于画布) ----
    enum class SceneMode { Canvas = 0, Map = 1 };
    void requestMapScene(int on) {
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({110, (float)(on ? 1 : 0), 0.0f, 0.0f});
    }
    void requestMapNew(int w, int h, int tw, int th, int layersN) {
        {
            std::lock_guard<std::mutex> lk(mapPendMu_);
            mapNewW_ = w; mapNewH_ = h; mapNewTW_ = tw; mapNewTH_ = th;
            mapNewLayers_ = layersN; mapNewValid_ = true;
        }
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({111, 0.0f, 0.0f, 0.0f});
    }
    void requestMapSetTileset(int w, int h, int cols, int rows, int margin, int spacing,
                              const uint32_t* argb, size_t argbN, const uint8_t* png, size_t pngN,
                              bool markDirty);
    // 背景板: map=false 画布 / true 地图; 图像 ARGB + 画布坐标矩形/不透明度
    void requestBgImage(bool map, int w, int h, const uint32_t* argb, size_t n);
    void requestBgParams(bool map, bool on, float x, float y, float w, float h, float opacity);
    void requestMapFillRect(int layer, int x0, int y0, int x1, int y1, uint32_t id) {
        {
            std::lock_guard<std::mutex> lk(mapPendMu_);
            mapRectQ_.push_back({layer, x0, y0, x1, y1, id});
        }
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({114, 0.0f, 0.0f, 0.0f});
    }
    // 单位长移: 同一层内把 (fx,fy) 的地块移动到 (tx,ty), 单步撤销
    void requestMapMoveTile(int layer, int fx, int fy, int tx, int ty) {
        {
            std::lock_guard<std::mutex> lk(mapPendMu_);
            mapMoveQ_.push_back({layer, fx, fy, tx, ty});
        }
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({175, 0.0f, 0.0f, 0.0f});
    }
    void requestMapApplyGrid(int layer, std::vector<uint32_t> ids, bool autoTile = false) {
        {
            std::lock_guard<std::mutex> lk(mapPendMu_);
            mapApplyGridQ_.push_back({layer, std::move(ids), autoTile});
        }
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({113, 0.0f, 0.0f, 0.0f});
    }
    // 平铺对象/中心类型更新后重排当前地图层衔接(修复旧占位中心/错配衔接, 单步撤销)
    void requestMapTilingRepair(int layer) {
        {
            std::lock_guard<std::mutex> lk(mapPendMu_);
            mapRepairQ_.push_back(layer);
        }
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({126, 0.0f, 0.0f, 0.0f});
    }
    void requestMapSetGrid(int layer, std::vector<uint32_t> ids) {
        {
            std::lock_guard<std::mutex> lk(mapPendMu_);
            mapGridQ_.push_back({layer, std::move(ids)});
        }
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({122, 0.0f, 0.0f, 0.0f});
    }
    // 删除地块集块后: 清除地图各瓦片层(含草稿层)中属于该块 tile id 的已绘制地块
    // 图集列数扩展: 旧 tile id 重映射到新列宽(在 requestMapSetTileset 之前排队执行)
    void requestMapRemapColumns(int oldCols, int oldRows, int newCols) {
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({167, (float)oldCols, (float)oldRows, (float)newCols});
    }
    // 外置/Base64 地块集填充块(flat = [atlasCols,colOff,atlasRow,cols,rows]*): 块内地块即使透明也算已填充
    void requestMapSetFillRects(std::vector<int> flat) {
        {
            std::lock_guard<std::mutex> lk(mapPendMu_);
            mapFillRectsQ_.push_back(std::move(flat));
        }
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({173, 0.0f, 0.0f, 0.0f});
    }
    void requestMapClearTiles(std::vector<uint32_t> ids) {
        {
            std::lock_guard<std::mutex> lk(mapPendMu_);
            mapClearTilesQ_.push_back(std::move(ids));
        }
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({166, 0.0f, 0.0f, 0.0f});
    }
    void requestMapFloodFill(int layer, int x, int y, uint32_t id) {
        {
            std::lock_guard<std::mutex> lk(mapPendMu_);
            mapFloodQ_.push_back({layer, x, y, id});
        }
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({115, 0.0f, 0.0f, 0.0f});
    }
    // 草稿空地图(独立尺寸的临时工作区, 不存档/不导出/不进图层列表): 开关 / 应用到当前层 / 清空
    void requestMapScratchMode(int on) {
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({148, (float)(on ? 1 : 0), 0.0f, 0.0f});
    }
    void requestMapScratchApply() {
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({149, 0.0f, 0.0f, 0.0f});
    }
    void requestMapScratchClear() {
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({150, 0.0f, 0.0f, 0.0f});
    }
    // 清空当前地图版面(全部图层地块+触发器对象; 保留尺寸/图层/地块集)
    void requestMapClearContent() {
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({159, 0.0f, 0.0f, 0.0f});
    }
    // 重置草稿为空白 32×32 (组装块/平铺化独立草稿切换用)
    void requestMapScratchReset() {
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({155, 0.0f, 0.0f, 0.0f});
    }
    // 调整地图瓦片尺寸(按锚点对齐; 裁切/新增空白)
    void requestMapResize(int w, int h, int ax, int ay) {
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({156, (float)w, (float)h, (float)ax, (int64_t)ay});
    }
    // 调整当前草稿地图尺寸(平铺化/组装块各自独立, 仅草稿层)
    void requestMapScratchResize(int w, int h, int ax, int ay) {
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({157, (float)w, (float)h, (float)ax, (int64_t)ay});
    }
    // 平铺化: 立即按 13 块模板重排整张草稿(八向衔接)
    void requestMapTilingApply() {
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({151, 0.0f, 0.0f, 0.0f});
    }
    // 平铺化: 重新识别草稿里的源地块集整块(结果写 mapTilingActiveOut_)
    void requestMapTilingProbe() {
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({152, 0.0f, 0.0f, 0.0f});
    }
    // 平铺化草稿地图持久化(独立文件, 不随 .emap 丢失)
    bool mapScratchDirty() const { return mapScratchDirty_.load(); }
    bool mapScratchSaveSync(const std::string& path);
    bool mapScratchLoadSync(const std::string& path);
    // 组装块草稿网格快照: 返回 [w,h,count, idx,id,...] (稀疏非空格)
    bool mapScratchGridSync(int& ow, int& oh, std::vector<int32_t>& out);
    // 吸色器: 查询屏幕坐标处可见的最上层地块 id (草稿模式取草稿层; 无地块返回 0)
    int mapPickTileSync(float sx, float sy);
    // 组装块分层叠加显示: 加载活动层下方/上方的只读 EPS 层(按 bottom->top 顺序)
    bool mapSetAssembleOverlaysSync(std::vector<std::string> below, std::vector<std::string> above);
    void requestMapLayer(int op, int layer, int value) {
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({116, (float)op, (float)layer, (float)value});
    }
    void requestMapUndo() { std::lock_guard<std::mutex> lk(mu_); if (queue_.size() < 4096) queue_.push_back({117, 0, 0, 0}); }
    void requestMapRedo() { std::lock_guard<std::mutex> lk(mu_); if (queue_.size() < 4096) queue_.push_back({118, 0, 0, 0}); }
    bool mapSaveSync(const std::string& path);
    // 地图本体 + 撤销/重做历史同步原子落盘(同一 rev, 避免 .emap/.hist 错位)
    bool mapSaveWithHistorySync(const std::string& path);
    bool mapExportTmxSync(const std::string& path);
    bool mapLoadSync(const std::string& path);
    bool mapSaveHistorySync(const std::string& path);
    // 异步落盘撤销/重做历史(不阻塞 UI; 引擎线程写)
    void requestMapSaveHistory(std::string path);
    std::vector<uint8_t> mapAtlasPngSync();
    // 小地图缩略图(同步): 返回 ARGB 宽高
    bool mapThumbnailSync(int maxSide, std::vector<uint32_t>& out, int& ow, int& oh);
    // RW 风格小地图底图(同步): 按层取瓦片均色 + Items 叠加, 返回 ARGB 宽高
    bool mapMinimapBaseSync(int maxSide, int baseLayer, int itemsLayer,
                            std::vector<uint32_t>& out, int& ow, int& oh);
    // 图层里查找指定 tile id 的格子(同步): out = [count, x0,y0,id0, ...]
    bool mapFindTilesSync(int layer, const std::vector<uint32_t>& ids, std::vector<int32_t>& out);
    // 读取指定图层格子的 tile id(同步; 空/越界返回 0) — 画笔「单位长移」长按判定用
    int mapTileAtSync(int layer, int x, int y);
    // 地图单位叠层(与地图同一 GL 帧绘制): 精灵纹理 / 实例列表 / 清空
    void mapUnitPutSprite(int id, int w, int h, const std::vector<uint32_t>& argb);
    void mapUnitSetInstances(std::vector<MapUnitInst>&& insts, float dpPx);
    void mapUnitReset();
    // Ground 底图层填充统计(同步): out = [groundLayer, missing, total, firstX, firstY]
    bool mapGroundFillSync(int out[5]);
    // Ground 层未填充连通区域(同步):
    // [layer, missing, total, regionCount, totalCells,
    //  (x0,y0,x1,y1,count,cellStart) * regionCount,
    //  (x,y) * totalCells]
    bool mapGroundRegionsSync(std::vector<int32_t>& out);
    // Ground 层未填充横向段(同步): [layer, missing, total, runCount, (y,x0,x1)*runCount]
    bool mapGroundRunsSync(std::vector<int32_t>& out);
    // Ground 填充统计(读渲染线程缓存原子量, 不排队)
    void mapGroundFillInfo(int out[5]) const {
        out[0] = mapGroundLayerA_.load();
        out[1] = mapGroundMissingA_.load();
        out[2] = mapGroundTotalA_.load();
        out[3] = mapGroundFirstXA_.load();
        out[4] = mapGroundFirstYA_.load();
    }
    // 地图视口: zoom,panX,panY,viewW,viewH,insetL,insetT
    void mapViewInfo(float out[7]) const {
        out[0] = mapVZoom_.load(); out[1] = mapVPanX_.load(); out[2] = mapVPanY_.load();
        out[3] = mapVW_.load(); out[4] = mapVH_.load();
        out[5] = mapVInL_.load(); out[6] = mapVInT_.load();
    }
    // 图层/触发器/瓦片属性编辑(排队到渲染线程)
    void requestMapClearHistory();
    void requestMapLayerAdd(int type);
    void requestMapLayerRemove(int layer);
    void requestMapLayerMove(int from, int to);
    void requestMapLayerName(int layer, const std::string& name);
    void requestMapLayerOpacity(int layer, float opacity);
    void requestMapObjectAdd(int layer, int x, int y, int w, int h,
                             const std::string& name, const std::string& type,
                             const std::string& props);
    void requestMapObjectUpdate(int layer, int id, int x, int y, int w, int h,
                                const std::string& name, const std::string& type,
                                const std::string& props);
    void requestMapObjectRemove(int layer, int id);
    void requestMapObjectSelect(int layer, int id);
    // 触发器选择锁定: layer<0 或 id<=0 = 自由模式(任意触发器可拖曳); 否则只允许拖曳/控制该触发器
    void requestMapTriggerLock(int layer, int id);
    void requestMapTilePropSet(uint32_t id, int flags, const std::string& name,
                               const std::string& tags);
    void requestMapTilePropRemove(uint32_t id);
    std::string mapLayerProps();
    std::string mapSelectedObject();
    std::string mapObjects();
    int mapObjsRev() const;
    std::string mapTilePropSync(uint32_t id);
    std::string mapTilePropsSync();
    int mapSelectedObjId() const { return mapSelObjId_.load(); }
    void requestMapCenterOn(float wx, float wy, bool animate) {
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({124, wx, wy, animate ? 1.0f : 0.0f});
    }
    // 恢复标签视口(z, panX, panY): 场景切换 resetView 之后应用
    void requestMapSetView(float z, float panX, float panY) {
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({138, z, panX, panY});
    }
    // Ground 未填充区域聚焦: 平滑动画到指定地图视口(zoom, panX, panY)
    void requestMapAnimateView(float z, float panX, float panY) {
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({164, z, panX, panY});
    }
    void requestMapStyle(uint32_t bg, bool border, uint32_t bc,
                         bool chkOn, int chkCell, uint32_t chkA, uint32_t chkB,
                         bool gridOn, bool gridCustomOn, int gridCell,
                         uint32_t gridColor, float gridAlpha, float gridLineW) {
        mapBgColor_.store(bg);
        mapBorderOn_.store(border);
        mapBorderColor_.store(bc);
        mapChkOn_.store(chkOn);
        mapChkCell_.store(chkCell);
        mapChkA_.store(chkA);
        mapChkB_.store(chkB);
        mapGridOn_.store(gridOn);
        mapGridCustomOn_.store(gridCustomOn);
        mapGridCell_.store(gridCell);
        mapGridColor_.store(gridColor);
        mapGridAlpha_.store(gridAlpha);
        mapGridLineW_.store(gridLineW);
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({136, 0.0f, 0.0f, 0.0f});
    }
    void requestMapLayerOpacityCommit(int layer, float oldOp, float newOp) {
        MapEditReq r; r.op = 13; r.a = layer; r.val = oldOp; r.val2 = newOp;
        queueMapEdit(std::move(r));
    }
    void mapSetSymmetry(bool on, int mode, float angleDeg) {
        mapSymOn_.store(on ? 1 : 0);
        mapSymMode_.store(mode == 4 ? 4 : 2);
        mapSymAngle_.store(std::max(0.f, std::min(180.f, angleDeg)));
    }
    void mapSetTool(int t) { mapTool_.store(t); }   // 选区/粘贴放置态独立于当前工具(同画布)
    // 地图图层显示模式: 0=全部 1=堆积(当前层及以下) 2=单层(仅当前层)
    void mapSetLayerViewMode(int m) {
        mapLayerViewMode_.store(std::max(0, std::min(2, m)));
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({136, 0.0f, 0.0f, 0.0f});
    }
    void mapSetTileId(uint32_t id) { mapTileId_.store(id); }
    // 印章(多格瓦片): 地块集里长按拖选出的一块(行优先, 1-based 图集 tile id, 0=空); w<=0 清除
    void mapSetStamp(int w, int h, std::vector<uint32_t>&& ids) {
        std::lock_guard<std::mutex> lk(stampMu_);
        mapStampLayers_.clear();
        if (w <= 0 || h <= 0 || (int)ids.size() != w * h) {
            mapStampW_ = 0; mapStampH_ = 0; mapStampIds_.clear();
        } else {
            mapStampW_ = w; mapStampH_ = h; mapStampIds_ = std::move(ids);
        }
    }
    // 多图层印章(组装块): 每层各自 w*h 格; 落笔按层写入对应地图层, 不影响其它层
    void mapSetStampLayers(int w, int h, std::vector<int>&& layers, std::vector<uint32_t>&& flat) {
        std::lock_guard<std::mutex> lk(stampMu_);
        mapStampLayers_.clear();
        if (w <= 0 || h <= 0 || layers.empty()) return;
        const size_t cells = (size_t)w * (size_t)h;
        if (flat.size() != cells * layers.size()) return;
        mapStampLayers_.reserve(layers.size());
        for (size_t i = 0; i < layers.size(); i++) {
            StampLayer sl;
            sl.layer = layers[i];
            sl.ids.assign(flat.begin() + (ptrdiff_t)(i * cells),
                          flat.begin() + (ptrdiff_t)((i + 1) * cells));
            mapStampLayers_.push_back(std::move(sl));
        }
    }
    void mapSetBrushSize(int s) { mapBrushSize_.store(s < 1 ? 1 : (s > 16 ? 16 : s)); }
    void mapSetEraseSize(int s) { mapEraseSize_.store(s < 1 ? 1 : (s > 16 ? 16 : s)); }
    // 图形工具: type 0=直线 1=矩形 2=椭圆 3=套索填充 4=多边形套索; fill 0=空心 1=填充
    void mapSetShape(int type, int fill) {
        mapShapeType_.store(type < 0 ? 0 : (type > 4 ? 4 : type));
        mapShapeFill_.store(fill != 0 ? 1 : 0);
    }
    // 拖动中的图形预览: [active, x0, y0, x1, y1](地块坐标)
    void mapShapeState(int* out) const {
        out[0] = mapShapeActive_.load();
        out[1] = mapShapeX0_.load();
        out[2] = mapShapeY0_.load();
        out[3] = mapShapeX1_.load();
        out[4] = mapShapeY1_.load();
    }
    void mapMarqueeState(int* out) const {
        out[0] = mapMarqueeHas_.load();
        out[1] = mapMarqueeX0_.load();
        out[2] = mapMarqueeY0_.load();
        out[3] = mapMarqueeX1_.load();
        out[4] = mapMarqueeY1_.load();
        out[5] = mapSelMode_.load();
    }
    // 框选模式: 0=基础框选(矩形) 1=套索框选; 切模式清掉旧选区
    void mapSetSelMode(int m) {
        const int v = m == 1 ? 1 : 0;
        if (mapSelMode_.load() == v) return;
        mapSelMode_.store(v);
        mapMarqueeHas_.store(0);
        mapMarqueeDrag_ = false;
        { std::lock_guard<std::mutex> lk(selPtsMu_); mapSelPts_.clear(); }
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({136, 0.0f, 0.0f, 0.0f});
    }
    int mapSelMode() const { return mapSelMode_.load(); }
    // 框选作用层: false=当前地块层(默认) true=全部地块层(只含可见且未锁定的地块层, 不含触发器层)
    void mapSetSelAllLayers(bool on) { mapSelAllLayers_.store(on ? 1 : 0); }
    int mapSelAllLayers() const { return mapSelAllLayers_.load(); }
    // 套索选区顶点(地块坐标): out[0]=n, 之后 x0,y0,...; 返回 n
    int mapSelPoints(int* out, int cap) const {
        std::lock_guard<std::mutex> lk(selPtsMu_);
        const int n = (int)(mapSelPts_.size() / 2);
        const int m = std::min(n, (cap - 1) / 2);
        out[0] = m;
        for (int i = 0; i < m; i++) {
            out[1 + i * 2] = mapSelPts_[(size_t)i * 2];
            out[2 + i * 2] = mapSelPts_[(size_t)i * 2 + 1];
        }
        return m;
    }
    // 框选裁剪/复制(同步): out = [w, h, x0, y0, allLayers, entryCount, (layer, ids[w*h])...]
    // 当前层: entryCount=1; 全部层: 每个在选区内有非空地块的可见未锁地块层一条。cut=true 时清空选区内非空地块(一步撤销)
    bool mapSelCaptureSync(bool cut, std::vector<int32_t>& out);
    // 框选删除(同步): 清空选区内非空地块(一步撤销)并清选区; 返回是否有有效选区/图层
    bool mapSelDeleteSync();
    // 清空选区(不删内容)
    void mapClearSelection() {
        mapMarqueeHas_.store(0);
        mapMarqueeDrag_ = false;
        { std::lock_guard<std::mutex> lk(selPtsMu_); mapSelPts_.clear(); }
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({136, 0.0f, 0.0f, 0.0f});
    }
    // 上次裁剪/复制粘贴: UI 线程传入剪贴板(每张地图由 Kotlin 各自保存)与初始左上角(ox,oy);
    // data = [entryCount, (layer, ids[w*h])...]; allLayers=false 时取第一条并在确认时写入当前层,
    // allLayers=true 时按各条记录的层号回写(全部地块层剪贴板)。进入放置态由确认/取消结束
    void mapSetPasteClip(int w, int h, int ox, int oy, bool allLayers, const std::vector<int32_t>& data);
    // 确认粘贴: 排队到渲染线程把幽灵当前落点写入当前图层(一步撤销)
    void requestMapPasteConfirm() {
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({131, 0.0f, 0.0f, 0.0f});
    }
    void mapCancelPaste() {
        mapPasteActive_.store(0);
        mapPasteGX_.store(-1);
        mapPasteGY_.store(-1);
    }
    void mapPasteState(int* out) const {
        out[0] = mapPasteActive_.load();
        out[1] = mapPasteGX_.load();
        out[2] = mapPasteGY_.load();
    }
    // ---- 自动平铺(宏瓷砖衔接): UI 下发 Wang 组元数据, 渲染线程在绘制时按 8 邻域自动换块 ----
    struct WangTileRef { uint32_t id; int w[8]; };
    struct WangSetData { std::vector<WangTileRef> tiles; };
    void mapSetAutoTile(int on) { mapAutoTile_.store(on != 0); }
    void mapSetAutoMeta(std::vector<WangSetData>&& sets) {
        std::lock_guard<std::mutex> lk(wangMu_);
        wangSets_ = std::move(sets);
        mapAutoMetaCount_.store((int)wangSets_.size());
    }
    // ---- 平铺化 13 块自动衔接(中心/8方向/4内角): 模板 = 3×7 / 3×10 的地块集整块 ----
    // 结构: cols=3, rows=7|10; ids 行优先存放整块图集 tile id(1-based).
    // 布局: 0..8 = 3×3 环(1=上边 3=左边 5=右边 7=下边, 0/2/6/8 外角, 4=中心),
    //       12/14 = 左上/右上内角, 18/20 = 左下/右下内角.
    struct TilingTemplate {
        int cols = 0, rows = 0;
        std::vector<uint32_t> ids;
        uint32_t at(int c, int r) const {
            if (c < 0 || r < 0 || c >= cols || r >= rows) return 0;
            const size_t i = (size_t)r * (size_t)cols + (size_t)c;
            return i < ids.size() ? ids[i] : 0;
        }
        uint32_t atLocal(int local) const { return at(local % 3, local / 3); }
    };
    void mapSetTilingMeta(std::vector<TilingTemplate>&& tpls) {
        {
            std::lock_guard<std::mutex> lk(tilingMu_);
            tilingTemplates_ = std::move(tpls);
        }
        mapTilingVisualDirty_.store(true);
        redrawReq_.store(true);
    }
    // 地图自动拼接配置: flat=[count,(tplIdx,layerIndex,flags,outerType,innerType)*,
    // typeCount,(typeId,toolCount,toolIds...,unitCount,unitIds...)*];
    // flags bit0=外八已设, bit1=内四已设; toolIds=中间地块(绘制工具), unitIds=周围外八+内四角色地块(平铺单位)
    void mapSetTilingMapConfigs(std::vector<int>&& flat) {
        std::lock_guard<std::mutex> lk(tilingMu_);
        mapTilingMapCfg_ = std::move(flat);
    }
    void mapSetTilingInner(int on) { mapTilingInner_.store(on != 0); }
    // 平铺化当前识别到的源地块集模板下标(UI 面板显示平铺衔接对象用); -1=未识别
    int mapTilingActive() const { return mapTilingActiveOut_.load(); }
    // 平铺化: 当前启用的平铺对象对应模板下标(>=0 时固定用它); mode 0=外八(无内角) 1=内四(仅内角)
    void mapSetTilingForced(int idx) {
        mapTilingForced_.store(idx < 0 ? -1 : idx);
        mapTilingVisualDirty_.store(true);
        redrawReq_.store(true);
    }
    void mapSetTilingMode(int m) {
        const int v = m == 1 ? 1 : 0;
        if (mapTilingMode_.load() != v) {
            mapTilingMode_.store(v);
            mapTilingVisualDirty_.store(true);
            redrawReq_.store(true);
        }
    }
    // 平铺化: 是否显示铺到地图上的角色颜色+方向标记(仅平铺化且启用平铺对象时开)
    void mapSetTilingMarksEnabled(int on) {
        const bool v = on != 0;
        if (mapTilingMarksOn_.load() != v) {
            mapTilingMarksOn_.store(v);
            mapTilingVisualDirty_.store(true);
        }
        redrawReq_.store(true);
    }
    // 平铺化: 当前选中平铺对象只显示自己已设置的角色标记(bit0..8 外八, bit9..12 内四)
    void mapSetTilingRoleMask(uint32_t mask) {
        if (mapTilingRoleMask_.load() != mask) {
            mapTilingRoleMask_.store(mask);
            mapTilingVisualDirty_.store(true);
            redrawReq_.store(true);
        }
    }
    void mapSetMarkerAtlas(int w, int h, const uint32_t* p, size_t n);
    // 地图 AUTO 标记: 具备平铺对象的瓦片 id 集合; 渲染线程按可见视口产出匹配格(扁平 [count,x,y,...])
    void mapSetAutoMarkIds(std::vector<uint32_t>&& ids) {
        std::sort(ids.begin(), ids.end());
        ids.erase(std::unique(ids.begin(), ids.end()), ids.end());
        { std::lock_guard<std::mutex> lk(mapAutoMarkMu_); mapAutoMarkIds_ = std::move(ids); }
        mapAutoMarkDirty_.store(true);
    }
    std::vector<int> mapAutoCells() const {
        std::lock_guard<std::mutex> lk(mapAutoCellsMu_);
        return mapAutoCellsOut_;
    }
    // 套索/多边形顶点(地块坐标): out[0]=n, 之后 x0,y0,x1,y1...; 返回 n
    int mapShapePoints(int* out, int cap) const {
        std::lock_guard<std::mutex> lk(shapePtsMu_);
        const int n = (int)(mapShapePts_.size() / 2);
        const int m = std::min(n, (cap - 1) / 2);
        out[0] = m;
        for (int i = 0; i < m; i++) {
            out[1 + i * 2] = mapShapePts_[(size_t)i * 2];
            out[2 + i * 2] = mapShapePts_[(size_t)i * 2 + 1];
        }
        return m;
    }
    int mapPickedTile() const { return mapPicked_.load(); }
    bool mapUnsaved() const { return mapUnsaved_.load(); }
    int mapThumbRev() const { return (int)mapThumbRev_.load(); }
    int mapUndoCount() const { return mapUndoN_.load(); }
    int mapRedoCount() const { return mapRedoN_.load(); }
    int mapSceneOn() const { return scene_.load(); }
    void mapLayerInfo(int out[4]) const {
        out[0] = mapLayerCountA_.load(); out[1] = mapActiveLayerA_.load();
        out[2] = (int)mapVisMaskA_.load(); out[3] = (int)mapLockMaskA_.load();
    }
    int mapW() const { return mapW_A_.load(); }
    int mapH() const { return mapH_A_.load(); }
    int mapTileW() const { return mapTileW_A_.load(); }
    int mapTileH() const { return mapTileH_A_.load(); }
    void mapTsInfo(int out[6]) const {
        out[0] = mapTsW_A_.load(); out[1] = mapTsH_A_.load();
        out[2] = mapTsColsA_.load(); out[3] = mapTsRowsA_.load();
        out[4] = mapTsMarginA_.load(); out[5] = mapTsSpacingA_.load();
    }
    void setAlphaLock(bool on) { alphaLock_.store(on); }
    // 裁剪工具栏「透明叠加」: false(默认)=半透明落定直接覆盖; true=over 混合
    void setSelectionAlphaOverlay(bool on) { sel_.setAlphaOverlay(on); }
    void setSelectionHoldMs(int ms) { sel_.setHoldMs(ms); }   // 选区内长按裁剪触发时长
    void setSelectionMagnifier(bool on) { sel_.setMagnifier(on); }   // 框选拖曳3秒放大镜开关
    void setSelectionAutoGrab(bool on) { sel_.setAutoGrab(on); }     // 选区松手自动抓取像素范围
    void requestSetLayerName(int idx, std::string name);
    void requestSetLayerOpacity(int idx, float o);
    std::string layerMetaJoined();   // UI 线程: namepermille...
    void refreshLayerMetaCache();    // 渲染线程: Canvas -> 缓存
    void setSelAllLayers(bool on) { selAllLayers_.store(on); sel_.setAllLayers(on); }
    void setSelShape(int s) { selShape_.store(s); }   // 0=方框 1=套索 2=魔棒
    void setOnion(bool on) { onionOn_.store(on); onionGen_.fetch_add(1); }   // 洋葱皮
    // 调整设置·画布外观(ARGB 0xRRGGBB, alphaPct 0..100, lineW100=线宽*100)
    void setCanvasStyle(int gridW, int gridH, int gridColor, int gridAlphaPct, int lineW100,
                        int chkTile, int chkA, int chkB, int bgColor);
    void setMagnifier(bool on) { magnifierOn_.store(on); }
    // 色阶实时预览: luts 4通道×256(每通道0..255), on=false关闭; 不改画布
    void setLevelsPreview(bool on, const int* luts);
    void requestApplyLevelsAll(const uint8_t luts[4][256]);
    void setPngCompress(int mode) { pngCompress_.store(std::max(0, std::min(2, mode))); }
    void viewState(float* z, float* px, float* py) const {
        *z = display_.zoom(); *px = display_.panX(); *py = display_.panY();
    }
    // 画布边缘标尺: zoom/pan + 视口尺寸/内缩, 7 个 float
    void canvasViewState(float* o) const {
        o[0] = display_.zoom(); o[1] = display_.panX(); o[2] = display_.panY();
        o[3] = (float)display_.viewW(); o[4] = (float)display_.viewH();
        o[5] = display_.insetL(); o[6] = display_.insetT();
    }
    // 小地图红框: 屏幕视口在画布中的归一化矩形(旧 UpdateViewport 的本地化; UI 每帧查询)
    void minimapViewportNormalized(float* out);
    // 2.5D: 视口在旋转后小地图 bbox 里的四角(归一化, 8 个 float), 红线按旋转方向画
    void minimapViewportQuad(float* out);
    float minimapContentAspect();   // 缩略图内容宽高比(2.5D 含层错位 pad)
    // 小地图归一化坐标 → 画布坐标(2.5D 旋转时逆变换, 与缩略图/红框同一套 bbox)
    void minimapPointToCanvas(float nx, float ny, float* out);
    void setViewState(float z, float px, float py) {
        display_.setView(z, px, py);
        screenFull_ = true;
    }
    // 后台返回: 与 snapshot 载入同队列, 确保在 load 之后恢复缩放/平移
    void requestSetView(float z, float px, float py) {
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({51, z, px, py});
    }
    // 小地图导航: animate=true 走平滑动画(点击), false 自由跟手(拖动)
    void requestAnimateViewCenter(float cx, float cy, bool animate) {
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({56, cx, cy, animate ? 1.0f : 0.0f});
    }
    // 时间轴: 循环区间/帧互换/图层重排/播放画笔/视角(zoom+pan)动画
    void requestSetLoopRange(int start, int end) {
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({57, (float)start, (float)end, 0.0f});
    }
    void requestSwapFrames(int a, int b) {
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({58, (float)a, (float)b, 0.0f});
    }
    void requestReorderFrame(int from, int to) {
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({62, (float)from, (float)to, 0.0f});
    }
    void requestReorderLayer(int from, int to) {
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({59, (float)from, (float)to, 0.0f});
    }
    // 单层帧交换/重排(只移动指定图层的帧内容, 其它层保持原位)
    void requestSwapLayerFrames(int layer, int a, int b) {
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({169, (float)layer, (float)a, (float)b});
    }
    void requestReorderLayerFrame(int layer, int from, int to) {
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({170, (float)layer, (float)from, (float)to});
    }
    void requestSetPlayBrush(bool on) {
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({60, on ? 1.0f : 0.0f, 0.0f, 0.0f});
    }
    void requestAnimateViewState(float z, float px, float py) {
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({61, z, px, py});
    }
    // 横竖屏/Surface 变化后强制整屏重绘(不依赖脏矩形)
    void requestRedraw() { redrawReq_.store(true); }
    int frameCountNow() const { return frameCount_.load(); }
    // 时间轴快速刷新: 一个 long 打包当前帧/总帧/播放/切帧忙/当前层/层数。
    // UI 只读原子量, 不解析 stats 字符串, 也不触发整屏重组。
    // 位: 0-15 帧 | 16-31 总帧 | 32 播放 | 33 切帧忙(异步切帧期间忽略帧号, 保留点击的乐观高亮)
    //     40-47 当前层 | 48-55 层数
    long long timelineTick() const {
        return (long long)(frameIdx_.load() & 0xFFFF)
             | ((long long)(frameCount_.load() & 0xFFFF) << 16)
             | ((long long)(playing_.load() ? 1 : 0) << 32)
             | ((long long)((frameBusy_.load() || canvasBusy_.load()) ? 1 : 0) << 33)
             | ((long long)(activeLayer_.load() & 0xFF) << 40)
             | ((long long)(layerCount_.load() & 0xFF) << 48);
    }
    std::vector<uint32_t> readRegion(int x, int y, int w, int h);   // 合成像素读取(调色板画布)
    // 上次裁剪目标像素(ABGR, 活动层); 供「裁剪导出」「新标签打开」使用
    bool lastCutPixels(std::vector<uint32_t>& out, int& w, int& h);
    int layerCountNow() const { return layerCount_.load(); }
    void canvasSize(int* w, int* h, int* layers) const {
        if (w) *w = canvas_.width();
        if (h) *h = canvas_.height();
        if (layers) *layers = canvas_.layers();
    }
    // 标签载入/旋转后按当前视口重新适应画布
    void requestResetView() {
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({18, 0.0f, 0.0f, 0.0f});
    }
    // 调试/回归脚本: 渲染线程执行, 结果追加到 logPath(仅调试构建使用)
    void debugScript(const std::string& text, const std::string& logPath);
    void requestScaleSel(int pctW, int pctH);
    void requestNewDocument(int w = 0, int h = 0);   // 标签栏: 新建画布(0=当前尺寸)
    void requestResizeCanvas(int w, int h, int ax, int ay);   // 调整当前标签画布尺寸
    void scaleSelection(int pctW, int pctH);
    void setTool(int t);                        // 0=画笔 1=框选 2=橡皮
    // 回放: 用项目画布视口直接显示回放帧(不覆盖项目像素/撤销), 每步由 JNI 推一帧
    struct ReplayImage {
        int w = 0, h = 0;
        std::vector<uint32_t> px;
    };
    void setReplayFrame(int w, int h, const uint32_t* px);
    void clearReplayFrame();
    bool replayFrameActive() const { return std::atomic_load(&replayImg_) != nullptr; }
    void setBrush(float canvasPx, uint32_t argb);   // 直径按画布像素
    void setBrushBuildup(bool on) { buildup_.store(on); }   // 叠色: 半透明笔在同一笔内累积
    // 笔刷预设(圆/方、硬度、间距、散射、长宽比、角度、流量); 默认值 = 原像素硬笔
    void setBrushStyle(int shape, int hardness, int spacing, int scatter,
                       int aspect, int angle, int flow) {
        brushShape_.store(shape == 1 ? 1 : 0);
        brushHardness_.store(std::max(0, std::min(100, hardness)));
        brushSpacing_.store(std::max(1, std::min(200, spacing)));
        brushScatter_.store(std::max(0, std::min(300, scatter)));
        brushAspect_.store(std::max(5, std::min(100, aspect)));
        brushAngle_.store(((angle % 360) + 360) % 360);
        brushFlow_.store(std::max(1, std::min(100, flow)));
    }
    // 连色画笔: 沿笔画把当前调色板全部颜色按顺序连成一串(一段一个颜色), 可调段长/渐变深度
    void setBrushChain(int on, int intervalPx, int depthPct) {
        brushChainOn_.store(on != 0 ? 1 : 0);
        brushChainInterval_.store(std::max(2, std::min(128, intervalPx)));
        brushChainDepth_.store(std::max(0, std::min(100, depthPct)));
    }
    void setChainPalette(const std::vector<uint32_t>& cols) {
        std::lock_guard<std::mutex> lk(chainPalMu_);
        chainPalSrc_ = cols;
    }
    void layerOp(int op, int arg);              // 0=加层 1=删活动层 2=选层
    SelectionTool& selTool() { return sel_; }
    void cropToSelection();
    void undo();
    void redo();
    void selectionScreenRect(int out[5]) const {   // UI 线程: 选区屏幕矩形+浮动态(每帧更新, 面板跟手用)
        out[0] = selScrX0_.load(); out[1] = selScrY0_.load();
        out[2] = selScrX1_.load(); out[3] = selScrY1_.load();
        out[4] = (selScrActive_.load() ? 1 : 0) | (selScrFloat_.load() ? 2 : 0);
    }
    // 离开应用立即缓存(渲染线程序列化+后台写盘); 快照写入带 fsync+原子 rename
    void requestSaveSnapshot(std::string path, bool wait);
    // 状态是否有未落盘变化(自动保存轮询用)
    bool snapshotDirty() const {
        return canvas_.revision() != lastSavedRev_.load() ||
               frameRev_.load() != lastSavedFrameRev_ ||
               selStateRev_ != lastSavedSelStateRev_ ||
               layerMetaRev_ != lastSavedLayerMetaRev_;
    }
    bool buttonDownNow() const { return buttonDown_.load(); }
    // 预览中(形状/渐变/多边形)不能自动存盘, 否则会把预览像素写进快照
    bool previewActiveNow() const { return gradActive_ || gradDragging_ || shActive_ || polyActive_; }
    bool inputIdleMs(int ms) const {
        const auto now = std::chrono::steady_clock::now();
        return std::chrono::duration_cast<std::chrono::milliseconds>(now - lastInputT_).count() >= ms;
    }
    void requestSaveSnapshotForce(std::string path) {        // 加载外部项目后强制落盘(绕过同 revision 跳过)
        lastSavedRev_.store(0);
        lastSavedFrameRev_ = 0;
        requestSaveSnapshot(std::move(path), false);
    }
    void requestLoadSnapshot(std::string path);              // 启动恢复
    void requestUndo();     // UI 线程: 入队到渲染线程执行
    void requestRedo();
    void requestOverlay(bool checker, bool grid);   // 棋盘格/网格开关
    void requestDeselect();                          // 结束当前选区(操作上下文切换)
    void requestTextColor(uint32_t nativeRgb);       // 添加文字浮层实时跟随调色板/HSV 换色
    void requestSelectAll();
    void requestQuickGrab();                         // 快速抓取: 选区收紧到选区内像素最大范围
    void requestZoomFit();
    void requestPasteLastCut();
    void requestCopySel();
    void requestDuplicateSel();
    void requestSetStretch(bool on);
    void requestSetPerspective(bool on);
    void requestFrameOp(int op, int arg);
    void requestSetRecord(bool on, std::string dir);
    void requestResumeRecord(std::string dir, int startCount, int elapsedMs);
    void recordUiAction(int kind, const std::string& label);   // 录制中: 追加 ui.csv 操作记录
    bool frameThumbApi(int frame, int layer, uint32_t* out, int n) { return frameThumb(frame, layer, out, n); }
    bool layerThumbApi(int frame, int layer, uint32_t* out, int n) { return layerThumb(frame, layer, out, n); }
    bool compositeThumbApi(uint32_t* out, int n) { return compositeThumb(out, n); }
    bool minimapThumbApi(uint32_t* out, int n) { return minimapThumb(out, n); }
    // 调整画布预览: 现生成 n×n 可见层合成缩略图(盒平均采样, 比 48² 缓存清晰)
    void makeCompositeThumbN(int n, std::vector<uint32_t>& out);
    // 导出预览(JNI 调用): 按导出模式在内存合成缩小版结果图(ARGB), 不写文件。
    bool exportPreview(int kind, int cols, int maxSide, std::vector<uint32_t>& out,
                       int* ow, int* oh, int* ocw, int* och, int* ocols, int* oframes);
    int thumbRevision() const { return thumbRev_.load(std::memory_order_relaxed); }
    // 时间轴结构版本: 帧/图层增删、重排、交换、读档后 +1。UI 据此刷新全部格子缩略图,
    // 且只在引擎真正处理完动作后 +1(避免 UI 先刷新读到旧缩略图, 非活动层格子永久残留)。
    int structRevision() const { return structRev_.load(std::memory_order_relaxed); }
    // 小地图面板开关: 打开时生成 192 采样, 关闭时不产生额外开销
    void requestSetMinimapActive(bool on) {
        std::lock_guard<std::mutex> lk(mu_);
        if (queue_.size() < 4096) queue_.push_back({55, on ? 1.0f : 0.0f, 0.0f, 0.0f});
    }
    void requestSelReset();
    void selectionUiRect(int out[18]);
    // 形状渐变预览状态: [0]active [1]shape [2]preset [3]range [4]tooLarge [5]angle [6]pos
    void gradUi(int out[7]);
    // 测距 UI 轻量数据(60Hz 轮询): on, x0,y0,x1,y1(画布), dragging, fixed, pending, sx0,sy0,sx1,sy1(屏幕)
    void measureUi(int out[12]);
    void requestDeleteSel();
    void requestConfirmSel();
    // 抽屉: 颜色调整/像素描边(基于选区浮层, 可取消还原)
    void requestSelAdjust(float h, float s, float b, float a, float blur,
                          bool sepOn, float sepY, float sepOrbit, float sepAngle, bool commit);
    void requestSelStroke(int mode, int size, int dirMask, bool outer, float depth, uint32_t color, bool commit);
    void requestSelGradient(int type, float angleDeg, int steps, int dither,
                            const std::vector<uint32_t>& colors,
                            const std::vector<float>& positions, bool commit);
    void requestSelRestore();
    void requestSelCancelPreview();
    void requestFloatToViewCenter();
    // 图层模式/平铺参数(正常/平铺/剪切蒙版) + 2.5D 叠层
    void requestSetLayerProps(int layer, int mode, int tw, int th, int ox, int oy,
                              bool showGrid, uint32_t gridColor, bool indep, int lockFrame, int blend);
    std::vector<int> layerPropsCopy();      // UI 线程: 每层 9 个值(mode,w,h,ox,oy,grid,color,indep,lock)
    void requestSet25D(bool on, int depth, int dir);
    void requestReset25DView();             // 旋转视角: yaw 归零
    void mode25DState(int out[3]);          // UI 线程: on,depth,dir
    bool isYawDragging25() const { return yawDrag25A_.load(std::memory_order_relaxed); }
    void requestCancelSel();
    void requestRotateSel(int quarter);      // 1=顺时针 3=逆时针
    void requestFlipSel(bool horizontal);
    void setImportImage(int w, int h, const std::vector<uint32_t>& px);
    void setImportTextImage(int w, int h, const std::vector<uint32_t>& px);
    void setImportRegion(int x, int y, int w, int h, const std::vector<uint32_t>& px);
    // 叠层切片导入: 每张图一层(按文件顺序), 图内纵向按 frameH 切帧; 层内帧数不足时保持最后一帧
    // depth>0 时同步开启 2.5D(与单张 sheet 叠层导入一致)
    void requestSliceImport(int canvasW, int frameH, int layers, int frames,
                            std::vector<std::string> names,
                            std::vector<int> layerW, std::vector<int> layerH,
                            std::vector<uint32_t> px, int depth = 0);
    // 单张 sheet 导入: 网格 cellW×cellH; framesAcross=横排是帧/竖排是层;
    // layered=true 每格成为一层的帧, false 则把交叉轴各格按顺序压成一帧; depth>0 时同步开启 2.5D
    void requestSheetImport(int sheetW, int sheetH, int cellW, int cellH, int cols, int rows,
                            int offX, int offY,
                            bool cropFrames, bool framesAcross, bool layered, int depth,
                            std::vector<uint32_t> px);
    void requestRotate25D(float deltaDeg);   // 小地图旋转按钮: 视角角增量
    // 时间轴打开时的双指旋转(非2.5D): 旋转查看角度(不改画布像素/叠层)
    void requestViewRotate(float deltaDeg);
    void requestResetViewRot();
    void requestFlip(bool horizontal);
    void requestGrayscale();
    // 灰度观看(只改屏幕显示, 不动画布像素)
    void setGrayView(bool on);
    // 回放用: 当前画布屏幕外接矩形 [x0,y0,x1,y1]
    void canvasScreenRect(int* r);
    void requestApplyLevels(int channel, int black, int white, float gamma, int outBlack, int outWhite);
    void levelsHistogram(int channel, int out[256]);   // UI 线程调用: 等待渲染线程算当前层通道直方图
    // 导出 PNG(包围盒 + 流式 deflate, 在渲染线程编码; 阻塞调用方直到完成/超时)
    std::string exportPngFile(const std::string& path, int scale);
    // 多帧/多模式导出: kind 2=精灵图 3=逐帧(PNG写进 path 目录) 4=GIF动画 5=叠层图(层×帧)
    std::string exportModeFile(const std::string& path, int kind, int scale, int cols, int delayMs);
    void exportInfo(int out[7]);   // w,h,frameCount,loopStart,loopEnd,layers,visibleLayers
    void setExportSkipHidden(bool on) { exportSkipHidden_.store(on, std::memory_order_relaxed); }
    void setExportOverlayFA(bool framesAcross) { exportOverlayFA_.store(framesAcross, std::memory_order_relaxed); }
    void setExportOverlayRev(bool rev) { exportOverlayRev_.store(rev, std::memory_order_relaxed); }
    void setExportLoopOnly(bool on) { exportLoopOnly_.store(on, std::memory_order_relaxed); }
    std::string exportPsdFile(const std::string& path);
    std::string stats();

private:
    void loop();
    void drainInput();
    void flushDirty();        // 落定收尾: 立即把画布脏区刷到屏幕
    void flushScreenDirty();  // 画布脏 tile -> mip 更新 + 屏幕脏矩形
    void sync25DPad();        // 2.5D 顶层位移同步给 display(适应窗口/缩放下限含叠层范围)
    void markScreenRect(int cx0, int cy0, int cx1, int cy1);
    void renderScreen();      // 视口合成: 按 zoom 选 LOD 级, 采样金字塔写屏幕 staging
    // 图层元数据快照(可见/锁定/名称/不透明度/模式/平铺/混合/2.5D): 轻量, 只覆盖元数据
    struct MetaState {
        std::vector<uint8_t> vis, lock, lmode, tlGrid, tlIndep, blend;
        std::vector<std::string> names;
        std::vector<float> opacity;
        std::vector<int> tlW, tlH, tlOX, tlOY, tlLock;
        std::vector<uint32_t> tlGridCol;
        bool m25on = false;
        int m25depth = 5, m25dir = 0;
    };
    // 整文档快照(画布尺寸/全部帧/图层元数据): 图层增删/重排、帧增删/重排、调整画布尺寸用
    struct DocState {
        int w = 0, h = 0, active = 0, layers = 0, frame = 0;
        int playFps = 12, loopStart = 0, loopEnd = -1;
        std::vector<std::vector<uint8_t>> frames;   // frameData_(当前帧已 storeFrameData)
        MetaState meta;
    };
    // 撤销栈(画笔一笔 = 一条记录, tile 级 COW; 总字节封顶)
    struct Hist {
        int kind = 0;    // 0=tile 1=fill 2=meta 3=doc
        int frame = 0;   // tile/fill 记录所属帧(切帧后撤销先切回该帧)
        Canvas::UndoRecord rec;
        std::vector<Canvas::Span> spans;   // 填充: 被改写的平坦行段(旧色=cBefore)
        uint32_t cBefore = 0, cAfter = 0;
        int fillLayer = 0;
        bool isFill = false;
        std::unique_ptr<MetaState> meta;
        std::unique_ptr<DocState> doc;
        size_t bytes = 0;
    };
    std::vector<Hist> undo_, redo_;
    size_t undoBytes_ = 0, redoBytes_ = 0;
    int selEditDepth_ = 0;      // 选区内部 edit-guard 嵌套深度
    bool selEditOwn_ = false;   // 当前这条记录是选区 guard 自己开的
    bool selMoveOpen_ = false;  // 异步落定(tickCommit)正在用一条撤销记录
    // 滑条类元数据(不透明度/平铺/2.5D)连续事件合并成一条撤销, 避免拖动一次几十步
    int metaCoalesceKey_ = -1;
    int64_t metaCoalesceMs_ = 0;
    bool metaCoalesce(int key);
    // 按标签保存撤销/重做栈: 切标签时把当前栈停放到 parkedHist_, 切回再挂回(只在内存, 上限64MB)
    struct ParkedHist { std::vector<Hist> undo, redo; size_t undoBytes = 0, redoBytes = 0; };
    std::map<int, ParkedHist> parkedHist_;
    std::deque<int> parkedOrder_;
    int histTabKey_ = -1;
    void parkTabHistory();
    void setTabHistoryKey(int id);
    void dropTabHistory(int id);
    void beginStrokeRecord();
    void endStrokeRecord();
    void discardOpenStrokeRecord();   // 快照存取前丢弃异常未收尾的记录, 防止恢复后合并成幽灵撤销步
    // 选区工具内部落像素的撤销边界(可嵌套); 异步落定 tickCommit 的跨帧记录由 selMoveOpen_ 管
    void selEditBegin();
    void selEditEnd();
    void closeSelMoveRecordIfDone();
    void pushHist(Hist&& h, bool recordStep);
    void trimUndo();
    void pushMetaUndo();
    void pushDocUndo();
    std::unique_ptr<MetaState> captureMeta();
    std::unique_ptr<DocState> captureDoc();
    void applyMetaState(const MetaState& m);
    void applyDocState(DocState&& d);
    void switchFrameForHistory(int f);
    size_t histBytes(const Hist& h) const;
    void recordReplayFrame();   // 录制开启时: 当前画布合成 PNG + 元数据一行
    void clearHistory();
    void serviceExport();
    std::string doMultiExport(const std::string& path, int kind, int scale, int cols, int delayMs);
    bool frameCanvasForExport(int f, Canvas& tmp);   // 把指定帧解到 tmp(当前帧直接用 canvas_ 的调用方处理)
    void composeFrameCell(int f, int scale, std::vector<uint32_t>& cell, int& cellW, int& cellH);
    void exportLoopRange(int& lo, int& hi);
    std::mutex exMu_;
    std::condition_variable exCv_;
    bool exPending_ = false, exDone_ = false;
    std::unique_ptr<PngExporter> pngJob_;   // 增量 PNG 导出(渲染线程每帧切一段)
    // 导出/切帧后台任务: 画布进入只读状态(渲染继续, 输入/画布写入延后), 任务在工作线程跑
    std::atomic<bool> canvasBusy_{false};
    std::atomic<bool> exportBusy_{false};
    std::atomic<bool> exportAbort_{false};
    std::atomic<bool> exportSkipHidden_{true};   // 导出时跳过隐藏图层(叠层图列表也不含隐藏层)
    std::atomic<bool> exportOverlayFA_{false};   // 叠层图排列: false=横排图层·竖排帧; true=横排帧·竖排图层
    std::atomic<bool> exportOverlayRev_{false};  // 叠层图反序: 从左上格起按相反方向排
    std::atomic<bool> exportLoopOnly_{true};     // 多帧导出只取时间轴循环区间(默认开, 与旧行为一致)
    std::thread exportTh_;
    std::thread dbgExportTh_;   // 调试命令 exportasync 的调用线程(模拟 Kotlin IO 协程)
    // 异步切帧: 工作线程序列化旧帧 + 反序列化新帧到临时 Canvas, 渲染线程一次 swap
    std::thread frameTh_;
    std::mutex frameMu_;
    std::atomic<bool> frameBusy_{false};
    std::atomic<bool> frameReady_{false};
    int frameOld_ = -1, frameTarget_ = -1;
    int framePending_ = -1;   // 切帧进行中又收到新目标(长按快切): 完成后继续切到最新目标
    std::vector<uint8_t> frameOut_;
    std::unique_ptr<Canvas> frameTmp_;
    void startFrameSwitch(int idx);
    void finishFrameSwitch();
    void joinExportJobs();   // 停止前等待后台导出完成(带 abort)
    std::atomic<bool> lvPending_{false};
    std::chrono::steady_clock::time_point measDownT_{};
    bool measMagShown_ = false;
    bool selMagWasShown_ = false;   // 框选放大镜显隐变化→整屏重绘一次
    std::atomic<int> lvChannel_{0};
    std::mutex lvMu_;
    std::condition_variable lvCv_;
    bool lvDone_ = false;
    int lvHist_[256] = {};
    std::atomic<bool> lvPrevOn_{false};
    std::atomic<bool> lvPrevDirty_{false};
    std::atomic<int> lvPrevIdx_{-1};
    uint8_t lvPrevBuf_[2][3][256] = {};
    uint8_t lvAllLut_[4][256] = {};
    std::atomic<bool> lvAllPending_{false};
    std::mutex lvAllMu_;
    int exScale_ = 1;
    int exCols_ = 4;
    int exDelay_ = 100;   // GIF 帧间隔 ms
    int exKind_ = 0;   // 0=PNG 1=PSD 2=精灵图 3=逐帧 4=GIF 5=叠层图
    std::string exPath_, exResult_;

    Canvas canvas_;
    std::mutex layerMetaMu_;
    std::vector<std::pair<std::string, int>> layerMetaCache_;
    std::mutex layerNameMu_;
    std::string layerNamePending_;
    GlDisplay display_;
    ComposePool pool_;
    std::thread th_;
    std::atomic<bool> running_{false};
    std::mutex mu_;
    struct Ev { int action; float x, y, z; int64_t t = 0; };
    std::vector<Ev> queue_;
    std::vector<int> pending_;   // 旧分帧合成队列(视口渲染后不再使用)
    MipPyramid mip_;
    // ---- 地图场景 ----
    std::atomic<int> scene_{0};
    MapDoc mapDoc_;
    MapRenderer mapR_;
    bool mapViewDirty_ = true;
    bool mapDocDirty_ = false;
    std::atomic<bool> mapUnsaved_{false};
    std::atomic<int> mapTool_{0};            // 0笔 1橡皮 2桶(区域消除) 3图形 4移动 5触发器
    std::atomic<uint32_t> mapTileId_{0};     // 1-based 图集 tile id, 0=空
    mutable std::mutex stampMu_;
    std::vector<uint32_t> mapStampIds_;
    int mapStampW_ = 0, mapStampH_ = 0;
    struct StampLayer { int layer = -1; std::vector<uint32_t> ids; };
    std::vector<StampLayer> mapStampLayers_;
    std::atomic<int> mapBrushSize_{1};       // 画笔边长(格): 1..16
    std::atomic<int> mapEraseSize_{1};       // 橡皮边长(格): 1..16
    // 图形工具(拖出直线/矩形/椭圆, 松开落笔为当前地块)
    // 对称绘制: 0=关 1=开; mode 2=2对称(单轴镜面) 4=4对称(双轴/四象限); angle=对称轴相对竖直顺时针角度
    std::atomic<int> mapSymOn_{0};
    std::atomic<int> mapSymMode_{2};
    std::atomic<float> mapSymAngle_{0.f};
    std::atomic<int> mapShapeType_{0};       // 0直线 1矩形 2椭圆
    std::atomic<int> mapShapeFill_{0};
    std::atomic<int> mapShapeActive_{0};
    std::atomic<int> mapShapeX0_{-1}, mapShapeY0_{-1}, mapShapeX1_{-1}, mapShapeY1_{-1};
    bool mapShapeDrag_ = false;
    int mapShapeStartTx_ = -1, mapShapeStartTy_ = -1;
    // 框选工具(工具 10): 地块选区(矩形/套索; 选中后裁剪/复制/上次裁剪粘贴)
    std::atomic<int> mapMarqueeHas_{0};
    std::atomic<int> mapMarqueeX0_{0}, mapMarqueeY0_{0}, mapMarqueeX1_{0}, mapMarqueeY1_{0};
    bool mapMarqueeDrag_ = false;
    std::atomic<int> mapSelMode_{0};          // 0=基础框选 1=套索框选
    std::atomic<int> mapSelAllLayers_{0};     // 框选作用层: 0=当前地块层 1=全部地块层
    mutable std::mutex selPtsMu_;
    std::vector<int> mapSelPts_;
    // 上次裁剪剪贴板(运行时; 每张地图在 Kotlin 侧各自保存一份, 不跨地图)
    mutable std::mutex mapPasteMu_;
    int mapPasteW_ = 0, mapPasteH_ = 0;
    bool mapPasteAllLayers_ = false;
    std::vector<uint32_t> mapPasteIds_;                                    // 当前层剪贴板
    std::vector<std::pair<int, std::vector<uint32_t>>> mapPasteLayerIds_;  // 全部层剪贴板: (层号,网格)
    std::atomic<int> mapPasteActive_{0};
    std::atomic<int> mapPasteGX_{-1}, mapPasteGY_{-1};
    // 套索/多边形顶点(地块坐标, 成对存放); UI 线程读, 渲染线程写 → 加锁
    mutable std::mutex shapePtsMu_;
    std::vector<int> mapShapePts_;
    // 自动平铺: Wang 组元数据(UI 线程写, 渲染线程读) + 开关
    std::atomic<bool> mapAutoTile_{false};
    std::atomic<int> mapAutoMetaCount_{0};
    mutable std::mutex wangMu_;
    std::vector<WangSetData> wangSets_;
    // 平铺化 13 块模板(UI 线程写, 渲染线程读) + 内角开关 + 本次笔画缓存
    mutable std::mutex tilingMu_;
    std::vector<TilingTemplate> tilingTemplates_;
    std::vector<int> mapTilingMapCfg_;   // 地图自动平铺配置(平铺对象绑定层+外八/内四标记), 由 Kotlin 下发
    std::atomic<bool> mapTilingInner_{true};
    bool mapTilingPrepared_ = false;
    int mapTilingActiveTpl_ = -1;
    std::atomic<int> mapTilingActiveOut_{-1};
    uint32_t mapTilingCenterId_ = 0;
    std::vector<uint8_t> mapTilingPalette_;   // scratchW*scratchH, 1=源地块集块占位
    bool mapTilingTap_ = false;               // 工具 8 点按待抬手执行
    std::atomic<int> mapTilingForced_{-1};    // 启用平铺对象对应模板下标; -1=未启用(用自动识别)
    std::atomic<int> mapTilingMode_{0};       // 0=外八角处理 1=内四角处理
    std::atomic<bool> mapTilingMarksOn_{false};      // 平铺化角色颜色+方向标记开关
    std::atomic<uint32_t> mapTilingRoleMask_{0x1FFFu}; // 角色标记显示掩码: bit0..8 外八, bit9..12 内四
    std::atomic<bool> mapTilingVisualDirty_{false};  // 平铺标记/模板变化需重绘
    std::atomic<bool> mapMarkerAtlasPending_{false};
    std::mutex mapMarkerAtlasMu_;
    int mapMarkerAtlasW_ = 0, mapMarkerAtlasH_ = 0;
    std::vector<uint32_t> mapMarkerAtlasPx_;
    // 单位叠层(UI 线程写入, 渲染线程消费并上传 GL 纹理/绘制)
    struct PendingUnitSprite {
        int id = 0, w = 0, h = 0;
        std::vector<uint32_t> px;
    };
    std::mutex mapUnitMu_;
    bool mapUnitDataDirty_ = false;
    bool mapUnitResetPending_ = false;
    std::vector<PendingUnitSprite> mapUnitSprites_;
    std::vector<MapUnitInst> mapUnitInsts_;
    float mapUnitDpPx_ = 2.625f;
    std::atomic<bool> mapScratchDirty_{false}; // 草稿有未落盘修改
    // 地图 AUTO 标记(平铺对象可平铺地块): id 集合 + 可见格输出
    mutable std::mutex mapAutoMarkMu_;
    std::vector<uint32_t> mapAutoMarkIds_;
    std::atomic<bool> mapAutoMarkDirty_{false};
    mutable std::mutex mapAutoCellsMu_;
    std::vector<int> mapAutoCellsOut_;
    void mapComputeAutoCells();
    std::atomic<int> mapPicked_{0};
    std::atomic<int> mapUndoN_{0}, mapRedoN_{0};
    std::atomic<int> mapLayerCountA_{0}, mapActiveLayerA_{0};
    std::atomic<uint32_t> mapVisMaskA_{0xFFFFFFFFu}, mapLockMaskA_{0u};
    std::atomic<int> mapW_A_{0}, mapH_A_{0}, mapTileW_A_{16}, mapTileH_A_{16};
    // Ground 底图层填充状态: layer(-1 无), missing, total, 第一个未填充格
    std::atomic<int> mapGroundLayerA_{-1}, mapGroundMissingA_{0}, mapGroundTotalA_{0};
    std::atomic<int> mapGroundFirstXA_{-1}, mapGroundFirstYA_{-1};
    std::atomic<int> mapTsW_A_{0}, mapTsH_A_{0}, mapTsColsA_{0}, mapTsRowsA_{0};
    std::atomic<float> mapVZoom_{1.f}, mapVPanX_{0.f}, mapVPanY_{0.f};
    std::atomic<int> mapVW_{0}, mapVH_{0};
    std::atomic<float> mapVInL_{0.f}, mapVInT_{0.f};
    std::atomic<int> mapSelObjId_{0}, mapSelObjLayer_{-1};
    std::atomic<int> mapTrigLockId_{0}, mapTrigLockLayer_{-1};
    std::atomic<int> mapTsMarginA_{0}, mapTsSpacingA_{0};
    std::atomic<uint32_t> mapThumbRev_{0};
    std::atomic<uint32_t> mapBgColor_{0xFF14181Eu};
    std::atomic<uint32_t> mapBorderColor_{0xFFFF8A3Du};
    std::atomic<bool> mapBorderOn_{true};
    std::atomic<bool> mapChkOn_{true};
    std::atomic<int> mapChkCell_{20};
    std::atomic<int> mapLayerViewMode_{0};
    std::atomic<uint32_t> mapChkA_{0xFF34383Fu};
    std::atomic<uint32_t> mapChkB_{0xFF272B31u};
    std::atomic<bool> mapGridOn_{true};
    std::atomic<bool> mapGridCustomOn_{false};
    std::atomic<int> mapGridCell_{20};
    std::atomic<uint32_t> mapGridColor_{0xFF808080u};
    std::atomic<float> mapGridAlpha_{0.55f};
    std::atomic<float> mapGridLineW_{1.f};
    bool mapScratchMode_ = false;   // 已切换到草稿地图视图(独立尺寸单层, 绘制落在草稿)
    float scratchSavedZoom_ = 1.f, scratchSavedPanX_ = 0.f, scratchSavedPanY_ = 0.f;
    bool scratchViewSaved_ = false;
    bool mapStroke_ = false;
    int mapLastTx_ = -1, mapLastTy_ = -1;
    // 一笔的包围盒 + 起笔图层(自动平铺在抬笔时按最终邻域统一重算)
    int mapStrokeLayer_ = -1;
    int mapStrokeMinX_ = 0, mapStrokeMaxX_ = -1, mapStrokeMinY_ = 0, mapStrokeMaxY_ = -1;
    bool mapBucket_ = false;
    bool mapTriggerDrag_ = false, mapTriggerMove_ = false;
    // 手柄缩放位掩码: 1=左 2=右 4=上 8=下 (可组合成角)
    int mapTrigHandle_ = 0;
    // 选中框外点空白: 单击只取消选择, 拖过阈值才新建(避免误触闪出 1x1)
    bool mapTrigPendingNew_ = false;
    float mapTrigDownSx_ = 0.f, mapTrigDownSy_ = 0.f;
    MapDoc::MapObject mapTrigOrigObj_{};
    bool mapTrigHasOrigObj_ = false;
    int mapTrigLayer_ = -1, mapTrigId_ = 0;
    int mapTrigOrigX_ = 0, mapTrigOrigY_ = 0;
    float mapTrigDownFx_ = 0.f, mapTrigDownFy_ = 0.f;
    int mapTrigStartTx_ = 0, mapTrigStartTy_ = 0;
    int mapBucketX_ = 0, mapBucketY_ = 0;
    bool mapSavedCanvasView_ = false;
    float savedCanvasZoom_ = 1.f, savedCanvasPanX_ = 0.f, savedCanvasPanY_ = 0.f;
    float savedRot25_ = 0.f;
    std::mutex mapPendMu_;
    int mapNewW_ = 0, mapNewH_ = 0, mapNewTW_ = 16, mapNewTH_ = 16, mapNewLayers_ = 1;
    bool mapNewValid_ = false;
    std::deque<std::vector<int>> mapFillRectsQ_;
    std::vector<uint32_t> mapTsArgb_;
    std::vector<uint8_t> mapTsPng_;
    int mapTsW_ = 0, mapTsH_ = 0, mapTsCols_ = 0, mapTsRows_ = 0, mapTsMargin_ = 0, mapTsSpacing_ = 0;
    bool mapTsValid_ = false;
    bool mapTsDirty_ = true;
    struct MapRectReq { int layer, x0, y0, x1, y1; uint32_t id; };
    struct MapMoveReq { int layer, fx, fy, tx, ty; };
    struct MapFloodReq { int layer, x, y; uint32_t id; };
    struct MapGridReq { int layer; std::vector<uint32_t> ids; bool autoTile = false; };
    struct MapEditReq {
        int op = 0, a = 0, b = 0, c = 0, d = 0, e = 0, f = 0;
        float val = 0.f, val2 = 0.f;
        std::string s1, s2, s3;
    };
    std::deque<MapRectReq> mapRectQ_;
    std::deque<MapMoveReq> mapMoveQ_;
    std::deque<MapFloodReq> mapFloodQ_;
    std::deque<MapGridReq> mapGridQ_;
    std::deque<MapGridReq> mapApplyGridQ_;
    std::deque<std::vector<uint32_t>> mapClearTilesQ_;
    std::deque<int> mapRepairQ_;
    std::deque<MapEditReq> mapEditQ_;
    std::string mapLayerPropsCache_, mapSelObjCache_, mapObjsCache_;
    // 背景板(0=画布 1=地图)
    std::mutex bgMu_;
    bool bgImgPending_ = false, bgImgMap_ = false;
    int bgImgW_ = 0, bgImgH_ = 0;
    std::vector<uint32_t> bgImgArgb_;
    bool bgOn_[2] = {false, false};
    float bgX_[2] = {0.f, 0.f}, bgY_[2] = {0.f, 0.f};
    float bgWf_[2] = {0.f, 0.f}, bgHf_[2] = {0.f, 0.f}, bgOp_[2] = {1.f, 1.f};
    std::atomic<int> mapObjsRev_{0};
    std::mutex mapStrMu_;
    // 同步引擎查询串行化: mapSyncMu_ 在 wait_for 时会释放, 若两个同步查询并发会互相覆盖
    // mapSyncDone_/mapSyncOk_/mapSyncFind* 等共享槽位, 导致其中一个拿到失败空结果.
    std::mutex mapSyncCallMu_;
    std::mutex mapSyncMu_;
    std::mutex mapHistMu_;
    std::string mapHistPath_;
    std::condition_variable mapSyncCv_;
    bool mapSyncDone_ = false, mapSyncOk_ = false, mapSyncWait_ = false, mapSyncPng_ = false;
    bool mapSyncThumb_ = false;
    int mapThumbMax_ = 220, mapThumbW_ = 0, mapThumbH_ = 0;
    std::vector<uint32_t> mapThumbOut_;
    int mapSyncMiniMax_ = 160, mapSyncMiniBase_ = -1, mapSyncMiniItems_ = -1;
    int mapSyncMiniW_ = 0, mapSyncMiniH_ = 0;
    std::vector<uint32_t> mapSyncMiniOut_;
    int mapSyncFindLayer_ = -1;
    std::vector<uint32_t> mapSyncFindIds_;
    std::vector<int32_t> mapSyncFindOut_;
    std::vector<int> mapSyncGroundOut_;
    std::vector<int32_t> mapSyncRegionsOut_;
    std::vector<int32_t> mapSyncGroundRunsOut_;
    // 渲染线程 Ground 统计缓存(按 mapDoc_.rev + 图层/尺寸/图集版本变化重算, 节流 120ms)
    uint64_t mapGroundStatsRev_ = 0;
    uint32_t mapGroundStatsAtlasRev_ = 0;
    int mapGroundStatsLayer_ = -2;
    int mapGroundStatsW_ = 0, mapGroundStatsH_ = 0;
    uint64_t mapGroundStatsTickMs_ = 0;
    void mapUpdateGroundStats();
    bool mapSyncSelCut_ = false;
    std::vector<int32_t> mapSyncSelOut_;
    uint32_t mapSyncTileId_ = 0;
    std::string mapSyncTilePropOut_;
    std::string mapSyncTilePropsOut_;
    std::string mapSyncPath_;
    int mapSyncGridW_ = 0, mapSyncGridH_ = 0;
    std::vector<int32_t> mapSyncGridOut_;
    int mapSyncPickedOut_ = 0;
    std::vector<uint8_t> mapSyncPngOut_;
    std::vector<std::string> mapOverlayBelowReq_, mapOverlayAboveReq_;
    void handleMapAction(const Ev& e);
    void queueMapEdit(MapEditReq&& r);
    void mapApplyScene(int on);
    void mapTouch(int action, float sx, float sy);
    void mapPaintTile(int tx, int ty);
    // 当前选区掩码: 返回选区外接框与逐格掩码(行优先); 套索按多边形填充, 矩形整块
    bool mapSelectionMask(int& x0, int& y0, int& x1, int& y1,
                          std::vector<uint8_t>& mask) const;
    void mapPasteCommit();
    void mapClearSelPaste() {
        mapMarqueeHas_.store(0);
        mapMarqueeDrag_ = false;
        { std::lock_guard<std::mutex> lk(selPtsMu_); mapSelPts_.clear(); }
        mapPasteActive_.store(0);
        mapPasteGX_.store(-1);
        mapPasteGY_.store(-1);
    }
    // 对称绘制展开: 输入落笔格 → 输出最多 4 个对称格(去重/越界过滤), out 需至少 8 个 int; 返回格数
    int mapSymExpand(int x, int y, int w, int h, int* out) const;
    // 地图真实图层: 用中间地块绘画/擦除时, 在局部 3×3 按平铺对象模板自动拼接 13 块衔接
    bool mapTilingMapLookup(uint32_t id, int layer, bool centerOnly, int& tplOut, bool& innerOut);
    bool mapTilingIsCenterTile(uint32_t id);
    bool mapTilingIsUnitTile(uint32_t id);
    void mapTilingAutoLocal(int layer, int cx, int cy);
    // 自动平铺: 重算 (x,y) 及其邻域, 选择与 8 邻域匹配的 Wang 瓦片
    void mapAutoTileRect(int layer, int x0, int y0, int x1, int y1);
    void mapAutoTileCell(int layer, int x, int y);
    const WangTileRef* mapFindWangTile(uint32_t id, int* setIdx) const;
    // 平铺化 13 块自动衔接: 找源地块集块(保护占位) + 选当前模板; 按 8 邻域重排草稿地形
    void mapTilingPrepare(bool ignoreForced = false);
    // mode: 0=完整(中心/外八/内四) 1=仅外八角处理(不含内角) 2=仅内四角处理
    int mapTilingApplyAll(int mode = 0);
    int mapTilingApplyRealLayer(int layer, bool fillNothing = false);
    void mapStrokeTo(int tx, int ty);
    void mapRefreshLayerAtomics();
    void mapMarkAllDirty();
    MapViewParams mapViewParams() const;
    bool screenFull_ = true;
    int fullBurst_ = 0;   // 尺寸/旋转后的强制整屏重绘帧数(防首帧上传失败留下空白缓冲)
    bool plainPathOn_ = true;   // 调试 A/B: 纯画布快路径
    bool runFillOn_ = true;     // 调试 A/B: 放大时按"画布像素→屏幕段"整段填充
    bool idleSleepOn_ = true;   // 空闲不重画 + 小睡(省空转), 调试可关
    std::chrono::steady_clock::time_point lastPresentT_{};   // 空闲前再热 400ms, 避免刚停手就降频/冷缓存
    std::atomic<bool> redrawReq_{false};
    std::atomic<bool> grayView_{false};   // 灰度观看(屏幕 shader), 不改像素
    // 小地图点击: 视角平滑动画(旧 PanToCanvasPixelAnimated, SmoothDamp 0.15s)
    bool viewAnimActive_ = false;
    bool viewAnimZoom_ = false;
    float viewAnimTX_ = 0.f, viewAnimTY_ = 0.f, viewAnimTZ_ = 1.f;
    float viewAnimTPX_ = 0.f, viewAnimTPY_ = 0.f;
    float viewAnimTau_ = 0.07f;   // 时间常数: 小地图点击 0.07s, 时间轴开合 0.25s
    std::chrono::steady_clock::time_point viewAnimLastT_{};
    std::atomic<bool> playBrush_{false};
    int sdX0_ = 0, sdY0_ = 0, sdX1_ = -1, sdY1_ = -1;
    bool lastCut_ = false;
    int lastCutX0_ = -1, lastCutY0_ = -1, lastCutX1_ = -1, lastCutY1_ = -1;
    int lastCutLayer_ = -1;

    std::atomic<int> fps_{0};
    std::atomic<int> lastFrameUs_{0}, maxFrameUs_{0};
    std::atomic<int> jank_{0}, over_{0};   // 上一秒超 8.3ms 的帧数
    std::atomic<int> thumbRev_{0};          // 缩略图缓存版本(小地图只在内容变化时重建位图)
    std::atomic<int> structRev_{0};         // 时间轴结构版本(帧/层重排/交换/增删后 +1)
    std::atomic<int> fillCaps_{0};          // 油漆桶超预算被回滚的次数(UI 提示用)
    // 油漆桶延迟到抬手再填: 第一指按下后若第二指加入(双指缩放)则直接丢弃,
    // 不会先填一块再回滚, 也不会在撤销栈里留下误触记录
    bool bucketPending_ = false;
    int bucketX_ = 0, bucketY_ = 0;
    void bucketFillAt(int cx, int cy, int64_t evt);
    std::atomic<int> lastCutSkip_{0};       // 上次裁剪因超限被跳过的次数(UI 提示用)
    std::atomic<bool> pickMode_{false};
    std::atomic<int> pickRemain_{0};        // 取色器剩余次数(两色混合=2)
    std::atomic<bool> pickMulti_{false};    // 多色取色(两色混合): 点画布外不取消
    std::atomic<bool> eraseMode_{false};
    std::atomic<int> fillTol_{0};
    std::atomic<int> shapeType_{0};      // 0直线 1矩形 2椭圆 3套索填充 4柳叶 6测距 7多边形套索
    std::atomic<bool> shapeFill_{false};
    bool shActive_ = false;              // 正在拖图形(屏幕预览)
    int shX0_ = 0, shY0_ = 0, shX1_ = 0, shY1_ = 0, shRad_ = 1;
    // 完美线条(Aseprite 三点 L 判定 + 最后一点字节回滚); 仅 1 画布像素笔宽启用
    std::atomic<bool> ppLine_{false};
    bool ppPrevOk_ = false, ppTailOk_ = false;
    int ppPrevX_ = 0, ppPrevY_ = 0, ppTailX_ = 0, ppTailY_ = 0;
    uint32_t ppPatch_ = 0;
    int ppPatchX_ = 0, ppPatchY_ = 0;
    bool ppPatchOk_ = false;
    void ppReset();
    void ppFeed(int x, int y, uint32_t color);
    void ppFeedSegment(int x0, int y0, int x1, int y1, uint32_t color);
    // 宽笔刷平滑: 延迟一点提交(Drawpile/Krita 式), 任意笔宽都削 L 角, 无需回滚
    bool ppPendOk_ = false;
    int ppPendX_ = 0, ppPendY_ = 0;
    int ppLastStampX_ = 0, ppLastStampY_ = 0;
    void ppFeedSmooth(int x, int y, uint32_t color, int radius);
    void ppStampAt(int x, int y, uint32_t color, int radius);
    void ppFlushSmooth(uint32_t color, int radius);
    // 套索 / 多边形套索 / 柳叶 / 测距 状态
    std::vector<int> lasso_;
    std::vector<int> poly_;
    bool polyActive_ = false;
    bool polyHeld_ = false;            // 手指按住(显示橡皮筋)
    int polyPressX_ = 0, polyPressY_ = 0, polyCurX_ = 0, polyCurY_ = 0;
    long long polyTapMs_ = 0;
    int polyTapX_ = 0, polyTapY_ = 0;
    long long polyLastUpMs_ = 0;       // 上一次落点时间(双击闭合判定)
    // 形状画布像素预览(旧项目 DrawShapePreview/Backup): 预览=画布像素, 与落层同源
    std::vector<int> shPrevIdx_;
    std::vector<uint32_t> shPrevOld_;
    int shPrevLayer_ = -1;
    void shapePrevBegin();
    void shapePrevRestore();
    void shapePrevCommit();
    void shapePrevPaint(const std::vector<int>& xy, uint32_t color, int layer);
    void cancelShapePreview();   // 恢复预览像素并丢弃本次形状(切工具/切标签/取消)
    // 形状渐变(自带 alpha 蒙版): 拖出方形/圆形 → 裁剪状态预览 → 应用/取消
    bool gradActive_ = false;    // 预览中(已写入画布, 等待应用)
    bool gradDragging_ = false;  // 正在拖形状
    int gradShape_ = 0;          // 0=方形 1=圆形
    int gradPreset_ = 0;         // 方形0..3(上下/下上/左右/右左, -1=自定义角度) 圆形0..1(中心实/边缘实)
    int gradX0_ = 0, gradY0_ = 0, gradX1_ = 0, gradY1_ = 0;
    int gradLayer_ = -1;
    int gradCw_ = 0, gradCh_ = 0;
    std::atomic<int> gradRangeA_{100};
    int gradRange_ = 100;
    std::atomic<int> gradAngleA_{90};
    int gradAngle_ = 90;         // 方形渐变方向(0..359°)
    std::atomic<int> gradPosA_{0};
    int gradPos_ = 0;            // 透明位置(淡出起点, 0..100%)
    Canvas::UndoRecord gradRec_;   // 渐变前的 tile 快照(预览/取消时还原)
    void gradApplyPreview();     // 恢复旧像素后按当前预设重画(实时预览)
    void gradCommit();           // 应用: 保留预览像素, 落一条撤销
    void gradCancel();           // 取消: 恢复旧像素, 丢弃记录
    void gradRefreshAnts();      // 更新蚂蚁线(方形=bbox, 圆形=椭圆轮廓)
    void gradPaintPixels();      // 按形状/预设把 alpha 渐变写进当前层(记录已开)
    bool leafActive_ = false;
    int leafX0_ = 0, leafY0_ = 0, leafX1_ = 0, leafY1_ = 0;
    bool measOn_ = false;
    bool measFixed_ = false;          // 固定起点模式
    bool measSetStartPending_ = false; // 等待下一击设置固定起点
    int measX0_ = 0, measY0_ = 0, measX1_ = 0, measY1_ = 0;
    // 换标签/新文档/载入快照: 测距浮层必须清掉, 否则会残留在新画布上
    void resetMeasureState() {
        measOn_ = false; measMagShown_ = false;
        measFixed_ = false; measSetStartPending_ = false;
    }
    std::atomic<float> leafW_{0.33f};
    std::atomic<bool> shapeRatio_{false};
    std::atomic<float> shapePx_{6.0f};
    std::atomic<bool> selAllLayers_{false};
    // 回放帧: UI 线程原子换 shared_ptr, 渲染线程每帧 load 一次, 不阻塞画布编辑状态
    std::shared_ptr<const ReplayImage> replayImg_;
    std::atomic<bool> stretchModeReq_{false};   // UI 线程写, 渲染线程 drain 时应用
    std::atomic<bool> perspectiveReq_{false};   // 透视变形模式; 与 stretch 互斥
    std::atomic<bool> alphaLock_{false};
    // 调试: 画笔事件分支统计
    std::atomic<int> dbgKind_{0}, dbgDownLock_{-1}, dbgAxisSeg_{0}, dbgGenSeg_{0},
        dbgLastDx_{0}, dbgLastDy_{0};
    std::atomic<int> selShape_{0};
    int appliedSelShape_ = -1;
    std::atomic<int> wandSkip_{0};
    std::atomic<uint32_t> frameRev_{0};
    std::atomic<bool> onionOn_{false};
    std::atomic<bool> magnifierOn_{true};
    std::atomic<int> pngCompress_{1};
    // 放大镜取样用画布风格(与主画布一致): 棋盘格/画布外背景(ABGR)
    float magChkTile_ = 10.f;
    uint32_t magChkA_ = 0xFF808080u, magChkB_ = 0xFFFFFFFFu, magBg_ = 0xFF0D1117u;
    std::atomic<uint32_t> onionGen_{1};
    std::vector<uint32_t> onionPrev_, onionNext_;
    int onionW_ = 0, onionH_ = 0;
    uint32_t onionBuiltGen_ = 0;
    void rebuildOnion();
    static void compositeFrameBlob(const std::vector<uint8_t>& blob, std::vector<uint32_t>& out,
                                   int w, int h, const Canvas& canvas);
    void makeThumbFromBlob(const std::vector<uint8_t>& blob, std::vector<uint32_t>& out);
    uint32_t lastSavedFrameRev_ = 0;
    // 选区/浮层/变换没有改画布 revision, 需要单独计数才能让快照保存它们
    uint64_t selStateRev_ = 0;
    uint64_t lastSavedSelStateRev_ = 0;
    uint32_t layerMetaRev_ = 0;
    uint32_t lastSavedLayerMetaRev_ = 0;
    void runDebugScript();
    int dbgId_ = 0;
    std::mutex dbgMu_;
    std::string dbgText_, dbgLog_;
    std::atomic<bool> dbgPending_{false};
    std::mutex importMu_;
    std::vector<uint32_t> importPx_;
    int importW_ = 0, importH_ = 0;
    bool importPending_ = false;
    bool importText_ = false;   // 文字: 走"裁剪中(复制浮层)"路径, 不是普通汇入
    // 大图分块导入(不经过浮层/裁剪): 直接写入当前层
    std::vector<uint32_t> impRegPx_;
    int impRegX_ = 0, impRegY_ = 0, impRegW_ = 0, impRegH_ = 0;
    bool impRegPending_ = false;
    // 叠层切片: 一次性替换当前画布为多图层/多帧工程
    struct SliceImportData {
        int w = 0, frameH = 0, layers = 0, frames = 0;
        int depth = 0;
        std::vector<std::string> names;
        std::vector<int> lw, lh;
        std::vector<uint32_t> px;
    };
    SliceImportData sliceImp_;
    bool sliceImpPending_ = false;
    void doSliceImport();
    struct SheetImportData {
        int sheetW = 0, sheetH = 0, cellW = 0, cellH = 0, cols = 0, rows = 0;
        int offX = 0, offY = 0;    // 初始裁剪偏移(网格起点)
        bool cropFrames = false, framesAcross = true, layered = false;
        int depth = 0;
        std::vector<uint32_t> px;
    };
    SheetImportData sheetImp_;
    bool sheetImpPending_ = false;
    void doSheetImport();
    void installImportedProject(int w, int h, int layers, int frameCount,
                                std::vector<std::vector<uint8_t>>& frames,
                                const std::vector<std::string>& names);
    // 抽屉颜色调整/像素描边参数
    std::mutex selOpMu_;
    bool textColorPending_ = false;
    uint32_t textColor_ = 0x000000u;
    bool selAdjPending_ = false;
    float selAdjH_ = 0, selAdjS_ = 1, selAdjB_ = 1, selAdjA_ = 1, selAdjBlur_ = 0;
    bool selAdjSepOn_ = false;
    float selAdjSepY_ = 0, selAdjSepOrbit_ = 0, selAdjSepA_ = 0;
    bool selAdjCommit_ = false;
    bool selStrokePending_ = false;
    int selStMode_ = 0, selStSize_ = 2, selStDir_ = 15;
    bool selStOuter_ = false;
    float selStDepth_ = 0.3f;
    uint32_t selStColor_ = 0xFF000000u;
    bool selStCommit_ = false;
    bool selGradPending_ = false;
    int selGradType_ = 0, selGradSteps_ = 0, selGradDither_ = 0;
    float selGradAngle_ = 0.f;
    std::vector<uint32_t> selGradColors_;
    std::vector<float> selGradPositions_;
    bool selGradCommit_ = false;
    bool selRestorePending_ = false;
    // 图层属性/2.5D 待执行参数
    std::mutex layerOpMu_;
    bool lypPending_ = false;
    int lypLayer_ = 0, lypMode_ = 0, lypW_ = 16, lypH_ = 16, lypOX_ = 0, lypOY_ = 0, lypLock_ = 0;
    int lypBlend_ = 0;
    bool lypShowGrid_ = false, lypIndep_ = false;
    uint32_t lypColor_ = 0x66FFFFFFu;
    bool m25Pending_ = false;
    bool m25On_ = false;
    int m25Depth_ = 5, m25Dir_ = 0;
    std::atomic<bool> m25OnA_{false};
    std::atomic<int> m25DepthA_{5}, m25DirA_{0};
    bool yawDrag25_ = false;          // 2.5D 单指拖动旋转视角中
    std::atomic<bool> yawDrag25A_{false};   // UI 线程读: 自转时让位手动旋转
    float yawLastX25_ = 0.f;
    float yawLastY25_ = 0.f;          // 纵向拖动也旋转: 起手方向锁定后按该轴算
    float viewRotDeg_ = 0.f;          // 非2.5D 临时查看旋转(时间轴打开时双指旋转, 关时间轴/切2.5D时归零)
    int yawAxis25_ = 0;               // 0=未定 1=横轴 2=纵轴(一次手势内锁定)
    float yawAccX25_ = 0.f, yawAccY25_ = 0.f;  // 起手判定累计
    float yawPend25_ = 0.f;           // 节流期间累计未应用的位移(不能丢, 否则快拖只转一点)
    int64_t yawLastT25_ = 0;          // 33ms 节流
    void applyYaw25D(float deg);      // 更新 raster/display/mip/屏幕
    std::mutex layerPropsMu_;
    std::vector<int> layerPropsCache_;
    void refreshLayerPropsCache();
    void selectionRectOp(int op);            // 0=90°CW 1=90°CCW 2=左右翻 3=上下翻
    // 画布快照(持久化): 只存已分配 tile(像素/纯色), 文件=EPXSNP1
    std::mutex snapMu_;
    std::condition_variable snapCv_;
    bool snapDone_ = true;
    std::string snapPath_;
    bool snapWait_ = false;
    std::atomic<uint64_t> lastSavedRev_{0};
    // 2.5D GPU 分层: 上次上传纹理时的画布内容版本
    uint64_t last25UploadRev_ = 0;
    uint64_t last25VisMask_ = 0;   // 上次上传时的可见层位图(可见性变化要重传)
    void applyLevelsImpl(int channel, int black, int white, float gamma, int outBlack, int outWhite);
    void applyLevelsAllImpl(const uint8_t luts[4][256]);
    // 快照序列化分帧作业: 自动保存(异步)不再一次性复制几十 MB 卡住渲染线程,
    // 每帧只推进 ~2MB; 内容一旦变化(用户继续画)就中止, 等下一次空闲重来。
    struct SnapJob {
        enum Phase { START, TILES, FRAMES, SELSTATE, NAMES, HIST, ENDMETA, THUMB, DONE };
        std::string path;
        bool wait = false;
        std::vector<uint8_t> buf;
        int phase = START;
        int lc = 0, l = 0, ti = 0;
        int count = 0;
        size_t frameIdx = 0;
        bool histOk = false, histRedo = false;
        size_t histIdx = 0;
        uint64_t rev = 0, frameRev = 0, selRev = 0, layerRev = 0;
        std::vector<uint32_t> thumb;
    };
    std::unique_ptr<SnapJob> snapJob_;
    bool snapshotStep(SnapJob& j, size_t budgetBytes);   // true=序列化完成
    void snapshotComplete(SnapJob& j);
    void tickSnapshot();
    void saveSnapshotNow(const std::string& path, bool wait);
    void saveSnapshotForce(const std::string& path) {
        lastSavedRev_.store(0);
        lastSavedFrameRev_ = 0;
        saveSnapshotNow(path, false);
    }
    void loadSnapshotNow(const std::string& path);
    std::atomic<int> selScrX0_{0}, selScrY0_{0}, selScrX1_{0}, selScrY1_{0};
    std::atomic<bool> selScrActive_{false}, selScrFloat_{false};
    std::vector<std::vector<uint8_t>> frameData_;
    int frame_ = 0;
    int frameLayerCount_ = 1;   // 旧项目: 图层是跨帧共享的行, 帧只是每层的像素
    void rewriteFramesDropLayer(int idx);
    void rewriteFramesMoveLayer(int from, int to);
    // 时间轴单层帧交换/重排(仅移动指定图层在帧间的数据与缩略图)
    void swapLayerFrames(int layer, int a, int b);
    void reorderLayerFrame(int layer, int from, int to);
    std::atomic<int> frameLimit_{0};
    std::atomic<int> frameCount_{1}, frameIdx_{0}, playing_{0};
    std::atomic<int> playFps_{12};
    std::atomic<int> loopStart_{0}, loopEnd_{-1};
    std::atomic<bool> recordOn_{false};
    std::atomic<int> recordN_{0};
    std::mutex recMu_;
    std::string recordDir_;
    std::chrono::steady_clock::time_point recordT0_{};
    int recordLastMs_ = 0;
    // 逐笔轨迹: x,y,dt 三元组(画布坐标, dt=距上一输入点ms); 与 meta.csv 一起落盘
    std::vector<int> recPts_;
    int64_t recPtsPrevMs_ = 0;
    void recPtsBegin(int64_t eventMs);                 // 落笔: 清空并记起点时间
    void recPtsAdd(int x, int y, int64_t eventMs);     // 输入点: 去重连续同像素, 上限 3000 点
    void recPtsClear();                                // 取消/切工具: 清空未提交轨迹
    std::string recPtsCsvLocked();                     // 已持 recMu_ 时生成 x:y:dt;... 
    std::chrono::steady_clock::time_point playNext_{};
    std::mutex thumbMu_;
    std::vector<std::vector<std::vector<uint32_t>>> frameThumbs_;   // [frame][layer][48*48]
    std::vector<uint32_t> minimapThumb_;                            // 小地图 192*192(全可见层合成)
    std::vector<uint32_t> compositeThumb_;                          // 当前帧合成 48*48(设置预览/小地图兜底)
    std::atomic<bool> minimapActive_{false};
    // 小地图同步: 叠层属性(layerMetaRev_)或帧状态(loadFrameData)变化后置脏,
    // 渲染循环里按 ~20Hz 重建, 避免播放/切帧/图层显隐时小地图停留在旧画面.
    std::atomic<bool> minimapDirty_{false};
    uint32_t minimapLastMeta_ = 0;
    std::chrono::steady_clock::time_point minimapRefreshAt_{};
    void markMinimapDirty() {
        if (minimapActive_.load(std::memory_order_relaxed))
            minimapDirty_.store(true, std::memory_order_relaxed);
    }
    void makeThumb(int frame, int layer, std::vector<uint32_t>& out);
    void makeCompositeThumb(std::vector<uint32_t>& out);
    void refreshFrameThumbs();
    void refreshAllFrameThumbs();   // 帧数/层数变化后: 所有帧格缩略图一起重建
    void refreshMinimapThumb();
    bool frameThumb(int frame, int layer, uint32_t* out, int n);
    bool layerThumb(int frame, int layer, uint32_t* out, int n);
    bool compositeThumb(uint32_t* out, int n);
    bool minimapThumb(uint32_t* out, int n);
    void serializeCanvas(std::vector<uint8_t>& out);
    bool deserializeCanvas(const uint8_t* d, size_t n);
    void storeFrameData();
    void loadFrameData(int idx);
    void applyFrame(int idx);
    std::mutex selUiMu_;
    int selUi_[18] = {0};   // 屏幕矩形 + 四角 + 旋转柄 + flags + 画布选区宽/高/旋转角
    std::mutex gradUiMu_;
    int gradUi_[7] = {0};   // 形状渐变状态缓存(active,shape,preset,range,tooLarge,angle,pos)
    std::atomic<int> pickColor_{0};
    std::atomic<int> pickPrev_{0};   // 上一笔取色(两次吸色间隔很短时供两色混合取第一色)
    std::atomic<int> pickSeq_{0};
    std::atomic<int> lastDirty_{0};
    std::atomic<int> pendingN_{0};   // 待合成 tile 数(分帧队列)
    std::atomic<int> drainMs_{0};    // 上一轮脏区从入队到排空的耗时
    bool draining_ = false;
    std::chrono::steady_clock::time_point drainT0_;
    std::atomic<int> compUs_{0};
    std::atomic<int> bandUs_{0}, upUs_{0};   // 调试: 整屏合成分带耗时 / AHB 上传耗时
    std::atomic<long long> loopTicks_{0};    // 渲染循环心跳(验证后台导出/切帧期间主循环没停)
    std::atomic<int> lastExportMs_{0}, lastExportTicks_{0};
    std::atomic<int> lastFrameSwitchMs_{0}, lastFrameSwitchTicks_{0};
    std::atomic<int> lastRawX_{0}, lastRawY_{0}, lastCvX_{0}, lastCvY_{0}, lastAct_{-1};
    std::atomic<int> cntDown_{0}, cntMove_{0}, cntUp_{0}, cntStamp_{0};
    std::atomic<int> prevX_{-1}, prevY_{-1}, curX_{-1}, curY_{-1}, prevDelta_{-1};
    std::atomic<int> inkPixels_{0};
    std::atomic<int> pendingW_{0}, pendingH_{0};
    std::atomic<int> insL_{0}, insT_{0}, insR_{0}, insB_{0};
    std::atomic<bool> insetsDirty_{false};

    int lastX_ = -1, lastY_ = -1;
    int colorIdx_ = 0;
    std::atomic<int> tool_{0};
    std::atomic<uint32_t> brushColor_{0xFFFFFFFFu};
    std::atomic<float> brushPx_{6.0f};   // 画布像素直径(不随缩放变化)
    std::atomic<bool> buildup_{false};
    std::atomic<int> brushShape_{0}, brushHardness_{100}, brushSpacing_{10};
    std::atomic<int> brushScatter_{0}, brushAspect_{100}, brushAngle_{0}, brushFlow_{100};
    // 连色画笔状态(调色板源在 UI 线程更新; 落笔时拷贝到 render 线程 chainPal_)
    std::atomic<int> brushChainOn_{0}, brushChainInterval_{24}, brushChainDepth_{25};
    mutable std::mutex chainPalMu_;
    std::vector<uint32_t> chainPalSrc_;
    std::vector<uint32_t> chainPal_;
    bool chainStroke_ = false;
    double chainDist_ = 0.0;
    int chainStart_ = 0;
    int chainInterval_ = 24, chainDepth_ = 25;
    uint32_t chainColorAt(double dist, uint32_t alphaByte) const;
    std::atomic<int> layerCount_{0}, activeLayer_{0};
    std::atomic<bool> buttonDown_{false};    std::chrono::steady_clock::time_point lastInputT_{};   // 画笔输入时间(空闲时允许后台搬移)
    std::atomic<bool> stress_{false};
    int stressPhase_ = 0;
    std::atomic<int> status_{0};   // 0=初始化中 1=就绪 2=失败
    // 选区 / 浮动选区
    SelectionTool sel_;
    bool selActive_ = false;
    int selX0_ = 0, selY0_ = 0, selX1_ = 0, selY1_ = 0;
    bool dragSel_ = false, dragMove_ = false;
    int dragStartX_ = 0, dragStartY_ = 0;
    bool floating_ = false;
    int fx_ = 0, fy_ = 0, fw_ = 0, fh_ = 0;
    std::vector<uint32_t> floatBuf_;
    std::atomic<int> selUs_{0}, moveUs_{0}, cropUs_{0};
};

} // namespace endpix
