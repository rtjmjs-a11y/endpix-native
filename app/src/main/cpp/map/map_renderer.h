#pragma once
#include "map_doc.h"
#include <GLES3/gl3.h>
#include <unordered_map>
#include <vector>

namespace endpix {

struct MapViewParams {
    float zoom = 1.f;
    float panX = 0.f, panY = 0.f;
    float inL = 0.f, inT = 0.f;
    int vw = 0, vh = 0;
    unsigned bgColor = 0xFF14181Eu;
    unsigned borderColor = 0xFFFF8A3Du;
    bool borderOn = true;
    // 地图专用棋盘格/网格线
    bool chkOn = true;
    int chkCell = 20;
    unsigned chkA = 0xFF34383Fu;
    unsigned chkB = 0xFF272B31u;
    bool gridOn = true;           // 单块网格线(按单个地块边界)
    bool gridCustomOn = false;    // 可调整网格线(世界像素格, 大小可调)
    int gridCell = 20;            // 可调整网格线格大小(世界像素)
    unsigned gridColor = 0xFF808080u;
    float gridAlpha = 0.55f;
    float gridLineW = 1.f;
    // 当前选中的触发器(高亮闪烁); pulse 0..1 由引擎按时间驱动
    int selLayer = -1;
    int selId = 0;
    float selPulse = 0.f;
    // 图层显示模式: 0=全部 1=堆积(当前层及以下) 2=单层(仅当前层)
    int layerViewMode = 0;
    // 触发器选择锁定: id>0 时其余触发器灰色显示, 只有锁定的触发器保持高亮
    int trigLockLayer = -1;
    int trigLockId = 0;
    // 平铺化: 给铺在地图上的当前平铺对象地块格显示颜色+方向标记
    bool tilingMarksOn = false;
    uint32_t tilingRoleIds[13] = {0};
    uint32_t tilingRoleMask = 0x1FFFu; // bit i=1: 显示角色 i (按当前外八/内四方向筛选)
    // 背景板: 画在棋盘/底色之上、地块之下(与画布一致); 矩形为地图世界坐标(像素)
    bool bgPlateOn = false;
    GLuint bgPlateTex = 0;
    float bgPlateX = 0.f, bgPlateY = 0.f, bgPlateW = 0.f, bgPlateH = 0.f;
    float bgPlateOpacity = 0.f;
};

// 地图单位叠层实例(与地图同一 GL 帧绘制, 避免 Compose 叠层在缩放/铺地块时与原生地图错帧闪烁)
enum : uint32_t {
    MU_SINGLE = 1u,      // 占地 1×1(精简标识: 框 + 右下三角)
    MU_GHOST = 2u,       // 放置幽灵
    MU_VOLUME = 4u,      // 显示完整单位体积(否则缩进单格)
    MU_BUILDING = 8u,
    MU_STRONG = 16u,     // 幽灵按住拖动中(半透明 + 更强描边)
    MU_HAS_FOOT = 32u,
    MU_HAS_CF = 64u,
    MU_RANGE = 128u,     // 显示单位有效射程(原游戏白色细圆圈)
};

struct MapUnitInst {
    int spriteId = 0;
    uint32_t teamColor = 0xFFD0F8F7u;   // ARGB
    uint32_t flags = 0;
    int tileW = 16, tileH = 16;
    int imgW = 0, imgH = 0;
    int foot[4] = {0, 0, 0, 0};         // l,t,r,b(相对锚定格)
    int cf[4] = {0, 0, 0, 0};
    int radius = 0;                     // 显示半径(map px; 0=不画)
    int range = 0;                      // 有效射程(map px; 0=不画; MU_RANGE 置位时画白色细圆圈)
    float cellX = 0.f, cellY = 0.f;     // 锚定格左上角(map px)
    float spawnX = 0.f, spawnY = 0.f;   // 生成点(map px)
    float alpha = 1.f;                  // 精灵透明度
};

// 地图渲染器: 单图集 + 每 chunk 实例缓冲 + 一次 instanced draw.
// GL 对象必须在渲染线程创建/使用/销毁.
class MapRenderer {
public:
    void init();
    void shutdown();
    void invalidateAll();
    // 上传平铺化角色标记图标图集(渲染线程调用, 4×4格 ARGB)
    void setMarkerAtlas(int w, int h, const std::vector<uint32_t>& argb);
    // 单位叠层: 精灵纹理(渲染线程调用, ARGB) / 实例列表 / 清空精灵缓存
    void putUnitSprite(int id, int w, int h, const std::vector<uint32_t>& argb);
    void clearUnitSprites();
    void setUnitInstances(std::vector<MapUnitInst> insts, float dpPx);
    // 返回 true 表示还有脏 chunk 没重建完, 需要下一帧继续.
    bool draw(MapDoc& doc, const MapViewParams& v);

private:
    struct ChunkBuf {
        GLuint vbo = 0;
        int count = 0;
    };
    struct TileInst {
        uint16_t x, y;
        uint32_t id;
    };
    struct UnitSprite {
        GLuint tex = 0;
        int w = 0, h = 0;
    };
    void drawUnitOverlay(const MapViewParams& v);
    GLuint prog_ = 0, quadVbo_ = 0, atlasTex_ = 0;
    GLuint solidProg_ = 0, objVbo_ = 0;
    GLuint patProg_ = 0;
    GLuint markProg_ = 0, markVbo_ = 0, markTex_ = 0;
    int markTexW_ = 0, markTexH_ = 0;
    std::unordered_map<int, UnitSprite> unitSprites_;
    std::vector<MapUnitInst> unitInsts_;
    float unitDpPx_ = 2.625f;
    GLint maPos_ = -1, maUv_ = -1, muZoom_ = -1, muPan_ = -1, muInset_ = -1, muScreen_ = -1, muTex_ = -1;
    GLint muAlpha_ = -1;
    GLint paPos_ = -1, puZoom_ = -1, puPan_ = -1, puInset_ = -1, puScreen_ = -1;
    GLint puRect_ = -1, puCell_ = -1, puColA_ = -1, puColB_ = -1, puMode_ = -1;
    GLint puTileWH_ = -1, puGColor_ = -1, puGAlpha_ = -1, puGLine_ = -1;
    GLint aPos_ = -1, aXY_ = -1, aId_ = -1;
    GLint uZoom_ = -1, uPan_ = -1, uInset_ = -1, uScreen_ = -1, uTex_ = -1;
    GLint uTileWH_ = -1, uCols_ = -1, uAtlas_ = -1, uMargin_ = -1, uSpacing_ = -1;
    GLint uAlpha_ = -1;
    GLint saPos_ = -1, suZoom_ = -1, suPan_ = -1, suInset_ = -1, suScreen_ = -1, suColor_ = -1;
    std::unordered_map<uint64_t, ChunkBuf> chunkBufs_;
    std::vector<TileInst> inst_;
    uint32_t atlasRev_ = 0;
    int atlasW_ = 0, atlasH_ = 0;
    bool ready_ = false;
};

} // namespace endpix
