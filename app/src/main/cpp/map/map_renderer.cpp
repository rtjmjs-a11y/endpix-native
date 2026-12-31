#include "map_renderer.h"
#include <algorithm>
#include <array>
#include <cmath>
#include <cstring>
#include <android/log.h>

#define MAP_LOGI(...) __android_log_print(ANDROID_LOG_INFO, "endpix", __VA_ARGS__)
#define MAP_LOGE(...) __android_log_print(ANDROID_LOG_ERROR, "endpix", __VA_ARGS__)

namespace endpix {

// 每个 chunk 一次 instanced draw: 共享 quad + 每 tile {x,y,id}. 全图 512² 只占 ~2MB 实例数据.
static const char* MAP_VS =
    "#version 300 es\n"
    "layout(location=0) in vec2 aPos;\n"
    "layout(location=1) in uvec2 aXY;\n"
    "layout(location=2) in uint aId;\n"
    "uniform float uZoom;\n"
    "uniform vec2 uPan, uInset, uScreen, uTileWH, uAtlas;\n"
    "uniform uint uCols;\n"
    "uniform float uMargin, uSpacing;\n"
    "out vec2 vUv;\n"
    "void main(){\n"
    "  vec2 tile = vec2(aXY);\n"
    "  vec2 mp = (tile + aPos) * uTileWH;\n"
    "  vec2 s = (mp - uPan) * uZoom + uInset;\n"
    "  gl_Position = vec4(s.x * 2.0 / uScreen.x - 1.0, 1.0 - s.y * 2.0 / uScreen.y, 0.0, 1.0);\n"
    "  uint li = aId - 1u;\n"
    "  uint col = li % uCols;\n"
    "  uint row = li / uCols;\n"
    "  vec2 uv0 = (vec2(float(col), float(row)) * (uTileWH + vec2(uSpacing)) + vec2(uMargin)) / uAtlas;\n"
    "  vUv = uv0 + aPos * uTileWH / uAtlas;\n"
    "}\n";

static const char* MAP_FS =
    "#version 300 es\n"
    "precision highp float;\n"
    "uniform sampler2D uTex;\n"
    "uniform float uAlpha;\n"
    "in vec2 vUv;\n"
    "out vec4 o;\n"
    "void main(){ vec4 c = texture(uTex, vUv); o = vec4(c.rgb, c.a * uAlpha); }\n";

static const char* SOLID_VS =
    "#version 300 es\n"
    "layout(location=0) in vec2 aPos;\n"
    "uniform float uZoom;\n"
    "uniform vec2 uPan, uInset, uScreen;\n"
    "uniform vec4 uRect;\n"
    "void main(){\n"
    "  vec2 s = (aPos - uPan) * uZoom + uInset;\n"
    "  gl_Position = vec4(s.x * 2.0 / uScreen.x - 1.0, 1.0 - s.y * 2.0 / uScreen.y, 0.0, 1.0);\n"
    "}\n";
static const char* SOLID_FS =
    "#version 300 es\n"
    "precision mediump float;\n"
    "uniform vec4 uColor;\n"
    "out vec4 o;\n"
    "void main(){ o = uColor; }\n";


// 地图背景图案: 棋盘格(世界坐标格) + 网格线(瓦片边界, 屏幕像素宽)
static const char* PAT_VS =
    "#version 300 es\n"
    "layout(location=0) in vec2 aPos;\n"
    "uniform float uZoom;\n"
    "uniform vec2 uPan, uInset, uScreen;\n"
    "uniform vec4 uRect;\n"
    "out vec2 vWorld;\n"
    "void main(){\n"
    "  vWorld = mix(uRect.xy, uRect.zw, aPos);\n"
    "  vec2 s = (vWorld - uPan) * uZoom + uInset;\n"
    "  gl_Position = vec4(s.x * 2.0 / uScreen.x - 1.0, 1.0 - s.y * 2.0 / uScreen.y, 0.0, 1.0);\n"
    "}\n";
static const char* PAT_FS =
    "#version 300 es\n"
    "precision highp float;\n"
    "uniform int uMode;\n"
    "uniform float uCell, uZoom, uLineW;\n"
    "uniform vec4 uColA, uColB, uGColor;\n"
    "uniform vec2 uTileWH;\n"
    "in vec2 vWorld;\n"
    "out vec4 o;\n"
    "void main(){\n"
    "  if (uMode == 0) {\n"
    "    vec2 c = floor(vWorld / max(1.0, uCell));\n"
    "    float p = mod(c.x + c.y, 2.0);\n"
    "    o = (p < 0.5) ? uColA : uColB;\n"
    "  } else if (uMode == 1) {\n"
    "    vec2 g = vWorld / uTileWH;\n"
    "    vec2 f = fract(g);\n"
    "    vec2 d = min(f, vec2(1.0) - f) * uTileWH * uZoom;\n"
    "    float m = min(d.x, d.y);\n"
    "    float a = 1.0 - smoothstep(max(0.0, uLineW * 0.5 - 0.5), uLineW * 0.5 + 0.5, m);\n"
    "    o = vec4(uGColor.rgb, uGColor.a * a);\n"
    "  } else {\n"
    "    float cs = max(1.0, uCell);\n"
    "    vec2 g = vWorld / cs;\n"
    "    vec2 f = fract(g);\n"
    "    vec2 d = min(f, vec2(1.0) - f) * cs * uZoom;\n"
    "    float m = min(d.x, d.y);\n"
    "    float a = 1.0 - smoothstep(max(0.0, uLineW * 0.5 - 0.5), uLineW * 0.5 + 0.5, m);\n"
    "    o = vec4(uGColor.rgb, uGColor.a * a);\n"
    "  }\n"
    "}\n";
// 平铺化角色标记图标: 世界坐标 + 图集UV, 与地图同一帧同一套相机矩阵绘制(不甩尾)
static const char* MARK_VS =
    "#version 300 es\n"
    "layout(location=0) in vec2 aPos;\n"
    "layout(location=1) in vec2 aUv;\n"
    "uniform float uZoom;\n"
    "uniform vec2 uPan, uInset, uScreen;\n"
    "out vec2 vUv;\n"
    "void main(){\n"
    "  vec2 s = (aPos - uPan) * uZoom + uInset;\n"
    "  gl_Position = vec4(s.x * 2.0 / uScreen.x - 1.0, 1.0 - s.y * 2.0 / uScreen.y, 0.0, 1.0);\n"
    "  vUv = aUv;\n"
    "}\n";
static const char* MARK_FS =
    "#version 300 es\n"
    "precision mediump float;\n"
    "uniform sampler2D uTex;\n"
    "uniform float uAlpha;\n"
    "in vec2 vUv;\n"
    "out vec4 o;\n"
    "void main(){ vec4 c = texture(uTex, vUv); o = vec4(c.rgb, c.a * uAlpha); }\n";

static GLuint compileMap(GLenum t, const char* src) {
    GLuint s = glCreateShader(t);
    glShaderSource(s, 1, &src, nullptr);
    glCompileShader(s);
    GLint ok = 0;
    glGetShaderiv(s, GL_COMPILE_STATUS, &ok);
    if (!ok) {
        char log[512];
        glGetShaderInfoLog(s, 512, nullptr, log);
        MAP_LOGE("map shader: %s", log);
    }
    return s;
}

void MapRenderer::init() {
    if (ready_) return;
    GLuint vs = compileMap(GL_VERTEX_SHADER, MAP_VS);
    GLuint fs = compileMap(GL_FRAGMENT_SHADER, MAP_FS);
    prog_ = glCreateProgram();
    glAttachShader(prog_, vs);
    glAttachShader(prog_, fs);
    glLinkProgram(prog_);
    GLint ok = 0;
    glGetProgramiv(prog_, GL_LINK_STATUS, &ok);
    if (!ok) {
        char log[512];
        glGetProgramInfoLog(prog_, 512, nullptr, log);
        MAP_LOGE("map link: %s", log);
    }
    glDeleteShader(vs);
    glDeleteShader(fs);
    aPos_ = 0;
    aXY_ = 1;
    aId_ = 2;
    uZoom_ = glGetUniformLocation(prog_, "uZoom");
    uPan_ = glGetUniformLocation(prog_, "uPan");
    uInset_ = glGetUniformLocation(prog_, "uInset");
    uScreen_ = glGetUniformLocation(prog_, "uScreen");
    uTex_ = glGetUniformLocation(prog_, "uTex");
    uTileWH_ = glGetUniformLocation(prog_, "uTileWH");
    uCols_ = glGetUniformLocation(prog_, "uCols");
    uAtlas_ = glGetUniformLocation(prog_, "uAtlas");
    uMargin_ = glGetUniformLocation(prog_, "uMargin");
    uSpacing_ = glGetUniformLocation(prog_, "uSpacing");
    uAlpha_ = glGetUniformLocation(prog_, "uAlpha");
    glGenBuffers(1, &quadVbo_);
    const float quad[8] = {0.f, 0.f, 1.f, 0.f, 0.f, 1.f, 1.f, 1.f};
    glBindBuffer(GL_ARRAY_BUFFER, quadVbo_);
    glBufferData(GL_ARRAY_BUFFER, sizeof(quad), quad, GL_STATIC_DRAW);

    GLuint svs = compileMap(GL_VERTEX_SHADER, SOLID_VS);
    GLuint sfs = compileMap(GL_FRAGMENT_SHADER, SOLID_FS);
    solidProg_ = glCreateProgram();
    glAttachShader(solidProg_, svs);
    glAttachShader(solidProg_, sfs);
    glLinkProgram(solidProg_);
    glGetProgramiv(solidProg_, GL_LINK_STATUS, &ok);
    if (!ok) {
        char log[512];
        glGetProgramInfoLog(solidProg_, 512, nullptr, log);
        MAP_LOGE("solid link: %s", log);
    }
    GLuint pvs = compileMap(GL_VERTEX_SHADER, PAT_VS);
    GLuint pfs = compileMap(GL_FRAGMENT_SHADER, PAT_FS);
    patProg_ = glCreateProgram();
    glAttachShader(patProg_, pvs);
    glAttachShader(patProg_, pfs);
    glLinkProgram(patProg_);
    glGetProgramiv(patProg_, GL_LINK_STATUS, &ok);
    if (!ok) {
        char log[512];
        glGetProgramInfoLog(patProg_, 512, nullptr, log);
        MAP_LOGE("pattern link: %s", log);
    }
    glDeleteShader(pvs);
    glDeleteShader(pfs);
    paPos_ = 0;
    puZoom_ = glGetUniformLocation(patProg_, "uZoom");
    puPan_ = glGetUniformLocation(patProg_, "uPan");
    puInset_ = glGetUniformLocation(patProg_, "uInset");
    puScreen_ = glGetUniformLocation(patProg_, "uScreen");
    puRect_ = glGetUniformLocation(patProg_, "uRect");
    puCell_ = glGetUniformLocation(patProg_, "uCell");
    puColA_ = glGetUniformLocation(patProg_, "uColA");
    puColB_ = glGetUniformLocation(patProg_, "uColB");
    puMode_ = glGetUniformLocation(patProg_, "uMode");
    puTileWH_ = glGetUniformLocation(patProg_, "uTileWH");
    puGColor_ = glGetUniformLocation(patProg_, "uGColor");
    puGAlpha_ = glGetUniformLocation(patProg_, "uGAlpha");
    puGLine_ = glGetUniformLocation(patProg_, "uLineW");
    glDeleteShader(svs);
    glDeleteShader(sfs);
    saPos_ = 0;
    suZoom_ = glGetUniformLocation(solidProg_, "uZoom");
    suPan_ = glGetUniformLocation(solidProg_, "uPan");
    suInset_ = glGetUniformLocation(solidProg_, "uInset");
    suScreen_ = glGetUniformLocation(solidProg_, "uScreen");
    suColor_ = glGetUniformLocation(solidProg_, "uColor");
    glGenBuffers(1, &objVbo_);
    // 平铺化角色标记图标程序
    {
        GLuint mvs = compileMap(GL_VERTEX_SHADER, MARK_VS);
        GLuint mfs = compileMap(GL_FRAGMENT_SHADER, MARK_FS);
        markProg_ = glCreateProgram();
        glAttachShader(markProg_, mvs);
        glAttachShader(markProg_, mfs);
        glLinkProgram(markProg_);
        glGetProgramiv(markProg_, GL_LINK_STATUS, &ok);
        if (!ok) {
            char log[512];
            glGetProgramInfoLog(markProg_, 512, nullptr, log);
            MAP_LOGE("mark link: %s", log);
        }
        glDeleteShader(mvs);
        glDeleteShader(mfs);
        maPos_ = 0;
        maUv_ = 1;
        muZoom_ = glGetUniformLocation(markProg_, "uZoom");
        muPan_ = glGetUniformLocation(markProg_, "uPan");
        muInset_ = glGetUniformLocation(markProg_, "uInset");
        muScreen_ = glGetUniformLocation(markProg_, "uScreen");
        muTex_ = glGetUniformLocation(markProg_, "uTex");
        muAlpha_ = glGetUniformLocation(markProg_, "uAlpha");
        glGenBuffers(1, &markVbo_);
    }
    ready_ = true;
    MAP_LOGI("map renderer init");
}

void MapRenderer::setMarkerAtlas(int w, int h, const std::vector<uint32_t>& argb) {
    if (w <= 0 || h <= 0 || argb.size() < (size_t)w * (size_t)h) return;
    if (!ready_) init();
    std::vector<uint8_t> rgba((size_t)w * (size_t)h * 4u);
    const size_t n = (size_t)w * (size_t)h;
    for (size_t i = 0; i < n; i++) {
        const uint32_t v = argb[i];
        rgba[i * 4 + 0] = (uint8_t)((v >> 16) & 255u);
        rgba[i * 4 + 1] = (uint8_t)((v >> 8) & 255u);
        rgba[i * 4 + 2] = (uint8_t)(v & 255u);
        rgba[i * 4 + 3] = (uint8_t)((v >> 24) & 255u);
    }
    if (!markTex_) glGenTextures(1, &markTex_);
    glBindTexture(GL_TEXTURE_2D, markTex_);
    glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, rgba.data());
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glBindTexture(GL_TEXTURE_2D, 0);
    markTexW_ = w;
    markTexH_ = h;
}

void MapRenderer::putUnitSprite(int id, int w, int h, const std::vector<uint32_t>& argb) {
    if (id <= 0 || w <= 0 || h <= 0 || argb.size() < (size_t)w * (size_t)h) return;
    if (!ready_) init();
    const size_t n = (size_t)w * (size_t)h;
    std::vector<uint8_t> rgba(n * 4u);
    for (size_t i = 0; i < n; i++) {
        const uint32_t v = argb[i];
        rgba[i * 4 + 0] = (uint8_t)((v >> 16) & 255u);
        rgba[i * 4 + 1] = (uint8_t)((v >> 8) & 255u);
        rgba[i * 4 + 2] = (uint8_t)(v & 255u);
        rgba[i * 4 + 3] = (uint8_t)((v >> 24) & 255u);
    }
    auto it = unitSprites_.find(id);
    GLuint tex = it != unitSprites_.end() ? it->second.tex : 0;
    if (!tex) glGenTextures(1, &tex);
    glBindTexture(GL_TEXTURE_2D, tex);
    glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, rgba.data());
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glBindTexture(GL_TEXTURE_2D, 0);
    unitSprites_[id] = {tex, w, h};
}

void MapRenderer::clearUnitSprites() {
    for (auto& kv : unitSprites_)
        if (kv.second.tex) glDeleteTextures(1, &kv.second.tex);
    unitSprites_.clear();
}

void MapRenderer::setUnitInstances(std::vector<MapUnitInst> insts, float dpPx) {
    unitInsts_ = std::move(insts);
    unitDpPx_ = dpPx > 0.1f ? dpPx : 2.625f;
}

void MapRenderer::shutdown() {
    clearUnitSprites();
    unitInsts_.clear();
    for (auto& kv : chunkBufs_)
        if (kv.second.vbo) glDeleteBuffers(1, &kv.second.vbo);
    chunkBufs_.clear();
    if (quadVbo_) { glDeleteBuffers(1, &quadVbo_); quadVbo_ = 0; }
    if (objVbo_) { glDeleteBuffers(1, &objVbo_); objVbo_ = 0; }
    if (solidProg_) { glDeleteProgram(solidProg_); solidProg_ = 0; }
    if (patProg_) { glDeleteProgram(patProg_); patProg_ = 0; }
    if (atlasTex_) { glDeleteTextures(1, &atlasTex_); atlasTex_ = 0; }
    if (markTex_) { glDeleteTextures(1, &markTex_); markTex_ = 0; }
    if (markVbo_) { glDeleteBuffers(1, &markVbo_); markVbo_ = 0; }
    if (markProg_) { glDeleteProgram(markProg_); markProg_ = 0; }
    if (prog_) { glDeleteProgram(prog_); prog_ = 0; }
    markTexW_ = markTexH_ = 0;
    ready_ = false;
    atlasRev_ = 0;
    atlasW_ = atlasH_ = 0;
}

void MapRenderer::invalidateAll() {
    for (auto& kv : chunkBufs_)
        if (kv.second.vbo) glDeleteBuffers(1, &kv.second.vbo);
    chunkBufs_.clear();
}

static void uploadAtlas(MapDoc& doc, GLuint* tex, int* wOut, int* hOut, uint32_t* revOut) {
    if (!tex) return;
    if (doc.atlas.empty() || doc.tsW <= 0 || doc.tsH <= 0) {
        if (*tex) { glDeleteTextures(1, tex); *tex = 0; }
        *wOut = *hOut = 0;
        *revOut = doc.atlasRev;
        return;
    }
    const int w = doc.tsW, h = doc.tsH;
    std::vector<uint8_t> rgba((size_t)w * (size_t)h * 4u);
    const size_t n = std::min(doc.atlas.size(), (size_t)w * (size_t)h);
    for (size_t i = 0; i < n; i++) {
        const uint32_t v = doc.atlas[i];   // Android ARGB 整数: 0xAARRGGBB
        rgba[i * 4 + 0] = (uint8_t)((v >> 16) & 255u);   // R
        rgba[i * 4 + 1] = (uint8_t)((v >> 8) & 255u);    // G
        rgba[i * 4 + 2] = (uint8_t)(v & 255u);           // B
        rgba[i * 4 + 3] = (uint8_t)((v >> 24) & 255u);   // A
    }
    if (!*tex) glGenTextures(1, tex);
    glBindTexture(GL_TEXTURE_2D, *tex);
    glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, w, h, 0, GL_RGBA, GL_UNSIGNED_BYTE, rgba.data());
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glBindTexture(GL_TEXTURE_2D, 0);
    *wOut = w; *hOut = h;
    *revOut = doc.atlasRev;
    MAP_LOGI("map atlas %dx%d", w, h);
}

// 单位叠层: 精灵 + 占用标识/幽灵全部用地图同一套相机矩阵在同一 GL 帧画出,
// 缩放/平移/铺地块时与地图同步, 不再依赖 Compose 叠层异步刷新(避免错帧闪烁).
void MapRenderer::drawUnitOverlay(const MapViewParams& v) {
    if (unitInsts_.empty() || v.zoom <= 1e-4f) return;
    if (!solidProg_ || !objVbo_ || !markProg_ || !markVbo_) return;
    const float zoom = v.zoom;
    const float dpPx = unitDpPx_ > 0.1f ? unitDpPx_ : 2.625f;
    const float strokePx = dpPx;
    const float ghostStrokePx = 1.5f * dpPx;

    // 分阶段批次: 阶段顺序即绘制顺序(同阶段内按颜色合批), 保证描边压在填充之上.
    constexpr int U_STAGES = 7;
    constexpr int O_STAGES = 11;
    using StageMap = std::unordered_map<uint32_t, std::vector<float>>;
    std::array<StageMap, U_STAGES> under;
    std::array<StageMap, O_STAGES> over;

    auto pack = [](float r, float g, float b, float a) -> uint32_t {
        auto q = [](float x) -> uint32_t {
            int iv = (int)std::lround(std::max(0.f, std::min(1.f, x)) * 255.f);
            return (uint32_t)std::max(0, std::min(255, iv));
        };
        return (q(a) << 24) | (q(r) << 16) | (q(g) << 8) | q(b);
    };
    auto addQuad = [](StageMap& m, uint32_t c, float x0, float y0, float x1, float y1) {
        if (x1 <= x0 || y1 <= y0) return;
        auto& o = m[c];
        o.insert(o.end(), {x0, y0, x1, y0, x1, y1, x0, y0, x1, y1, x0, y1});
    };
    auto addTri = [](StageMap& m, uint32_t c, float x0, float y0, float x1, float y1, float x2, float y2) {
        auto& o = m[c];
        o.insert(o.end(), {x0, y0, x1, y1, x2, y2});
    };
    auto addLine = [](StageMap& m, uint32_t c, float x0, float y0, float x1, float y1,
                      float widthWorld, bool squareCap) {
        const float dx = x1 - x0, dy = y1 - y0;
        const float len = std::sqrt(dx * dx + dy * dy);
        if (len < 1e-6f || widthWorld <= 0.f) return;
        const float ux = dx / len, uy = dy / len;
        const float hw = widthWorld * 0.5f;
        const float px = -uy * hw, py = ux * hw;
        float ax = x0, ay = y0, bx = x1, by = y1;
        if (squareCap) { ax -= ux * hw; ay -= uy * hw; bx += ux * hw; by += uy * hw; }
        auto& o = m[c];
        o.insert(o.end(), {
            ax + px, ay + py, bx + px, by + py, bx - px, by - py,
            ax + px, ay + py, bx - px, by - py, ax - px, ay - py
        });
    };
    auto addRectStroke = [&](StageMap& m, uint32_t c, float x0, float y0, float x1, float y1,
                             float swScreen, float z) {
        const float t = swScreen / z * 0.5f;
        if (t <= 0.f) return;
        addQuad(m, c, x0 - t, y0 - t, x1 + t, y0 + t);
        addQuad(m, c, x0 - t, y1 - t, x1 + t, y1 + t);
        addQuad(m, c, x0 - t, y0 - t, x0 + t, y1 + t);
        addQuad(m, c, x1 - t, y0 - t, x1 + t, y1 + t);
    };
    auto addDashedLine = [&](StageMap& m, uint32_t c, float x0, float y0, float x1, float y1,
                             float widthWorld, float dashLen) {
        const float dx = x1 - x0, dy = y1 - y0;
        const float len = std::sqrt(dx * dx + dy * dy);
        if (len < 1e-6f || dashLen <= 1e-5f) return;
        const float ux = dx / len, uy = dy / len;
        for (float s = 0.f; s < len; s += dashLen * 2.f) {
            const float e = std::min(len, s + dashLen);
            addLine(m, c, x0 + ux * s, y0 + uy * s, x0 + ux * e, y0 + uy * e, widthWorld, false);
        }
    };
    auto addDashedRect = [&](StageMap& m, uint32_t c, float x0, float y0, float x1, float y1,
                             float widthWorld, float dashLen) {
        addDashedLine(m, c, x0, y0, x1, y0, widthWorld, dashLen);
        addDashedLine(m, c, x1, y0, x1, y1, widthWorld, dashLen);
        addDashedLine(m, c, x1, y1, x0, y1, widthWorld, dashLen);
        addDashedLine(m, c, x0, y1, x0, y0, widthWorld, dashLen);
    };

    for (const auto& u : unitInsts_) {
        if (u.tileW <= 0 || u.tileH <= 0) continue;
        const bool single = (u.flags & MU_SINGLE) != 0;
        const bool strong = (u.flags & MU_STRONG) != 0;
        const bool showVolume = (u.flags & MU_VOLUME) != 0;
        const bool isGhost = (u.flags & MU_GHOST) != 0;
        const uint32_t team = u.teamColor;
        const float tr = ((team >> 16) & 255u) / 255.f;
        const float tg = ((team >> 8) & 255u) / 255.f;
        const float tb = (team & 255u) / 255.f;
        auto tcol = [&](float a) { return pack(tr, tg, tb, a); };
        auto blk = [&](float a) { return pack(0.f, 0.f, 0.f, a); };
        const float cellX = u.cellX, cellY = u.cellY;
        const float tw = (float)u.tileW, th = (float)u.tileH;
        const float cellWscr = tw * zoom, cellHscr = th * zoom;
        const float base = std::min(cellWscr, cellHscr);

        // ---------- 精灵下层: 占地格 / 占用底 ----------
        if (!single) {
            if (showVolume && (u.flags & MU_HAS_FOOT)) {
                int l = std::min(u.foot[0], u.foot[2]);
                int r = std::max(u.foot[0], u.foot[2]);
                int t = std::min(u.foot[1], u.foot[3]);
                int b = std::max(u.foot[1], u.foot[3]);
                if (!(l == 0 && t == 0 && r == 0 && b == 0)) {
                    const int cols = r - l + 1, rows = b - t + 1;
                    if (cols > 0 && rows > 0) {
                        const float fx0 = cellX + l * tw;
                        const float fy0 = cellY + t * th;
                        const float fx1 = fx0 + cols * tw;
                        const float fy1 = fy0 + rows * th;
                        const float fillA = strong ? 0.20f : 0.18f;
                        const float lineA = strong ? 0.60f : 0.50f;
                        const float sw = (isGhost && strong) ? (ghostStrokePx * 1.15f) : (strokePx * 1.4f);
                        for (int yy = 0; yy < rows; yy++)
                            for (int xx = 0; xx < cols; xx++)
                                addQuad(under[0], tcol(fillA), cellX + (l + xx) * tw,
                                        cellY + (t + yy) * th,
                                        cellX + (l + xx + 1) * tw,
                                        cellY + (t + yy + 1) * th);
                        const float lw = (sw * 0.6f) / zoom;
                        for (int xx = 0; xx <= cols; xx++) {
                            const float sx = fx0 + xx * tw;
                            addLine(under[1], tcol(lineA), sx, fy0, sx, fy1, lw, false);
                        }
                        for (int yy = 0; yy <= rows; yy++) {
                            const float sy = fy0 + yy * th;
                            addLine(under[1], tcol(lineA), fx0, sy, fx1, sy, lw, false);
                        }
                        const float ow = cols * cellWscr, oh = rows * cellHscr;
                        const float darkW = std::max(sw,
                            std::min(sw * 2.2f, std::min(ow, oh) * 0.3f));
                        const float expW = (darkW * 0.5f) / zoom;
                        addRectStroke(under[2], blk(0.78f), fx0 - expW, fy0 - expW,
                                      fx1 + expW, fy1 + expW, darkW, zoom);
                        addRectStroke(under[3], tcol(std::min(0.98f, lineA * 2.f)), fx0, fy0,
                                      fx1, fy1, sw * 1.15f, zoom);
                    }
                }
            }
            addQuad(under[4], blk(strong ? 0.20f : 0.15f), cellX, cellY, cellX + tw, cellY + th);
            addQuad(under[5], tcol(strong ? 0.24f : 0.18f), cellX, cellY, cellX + tw, cellY + th);
            if (showVolume && (u.flags & MU_HAS_CF)) {
                const int* cf = u.cf;
                const float cx0 = cellX + cf[0] * tw;
                const float cy0 = cellY + cf[1] * th;
                const float cw = (cf[2] - cf[0] + 1) * tw;
                const float chh = (cf[3] - cf[1] + 1) * th;
                if (cw > 0.f && chh > 0.f) {
                    addDashedRect(under[6], tcol(strong ? 0.42f : 0.22f), cx0, cy0,
                                  cx0 + cw, cy0 + chh, strokePx / zoom, (strokePx * 4.f) / zoom);
                }
            }
        }

        // ---------- 精灵上层: 占用标识 ----------
        auto addSpawnMark = [&](float cx, float cy) {
            const float halfS = std::max(2.f, std::min(4.f, strokePx * 2.5f));
            const float darkWS = std::max(strokePx * 2.f, 2.f);
            const float lightWS = std::max(strokePx, 1.f);
            const float halfW = halfS / zoom;
            addLine(over[1], blk(0.8f), cx - halfW, cy, cx + halfW, cy, darkWS / zoom, true);
            addLine(over[1], blk(0.8f), cx, cy - halfW, cx, cy + halfW, darkWS / zoom, true);
            addLine(over[2], tcol(1.f), cx - halfW, cy, cx + halfW, cy, lightWS / zoom, true);
            addLine(over[2], tcol(1.f), cx, cy - halfW, cx, cy + halfW, lightWS / zoom, true);
        };

        if (single) {
            const float cap = std::max(base * 0.12f, 1.2f);
            float wS = strong ? ghostStrokePx : strokePx * 1.15f;
            wS = std::min(cap, std::max(std::min(1.6f, cap), wS));
            float darkWS = wS + strokePx * 1.4f;
            darkWS = std::min(base * 0.3f, std::max(wS, darkWS));
            addRectStroke(over[3], blk(strong ? 0.72f : 0.62f), cellX, cellY,
                          cellX + tw, cellY + th, darkWS, zoom);
            addRectStroke(over[4], tcol(strong ? 0.99f : 0.95f), cellX, cellY,
                          cellX + tw, cellY + th, wS, zoom);
            const float arm = std::max(base * 0.34f, 2.5f) / zoom;
            const float x1 = cellX + tw, y1 = cellY + th;
            addTri(over[5], tcol(strong ? 0.99f : 0.95f), x1, y1 - arm, x1 - arm, y1, x1, y1);
            const float olw = std::max(wS * 0.65f, 1.f) / zoom;
            addLine(over[6], blk(0.55f), x1, y1 - arm, x1 - arm, y1, olw, false);
            addLine(over[6], blk(0.55f), x1 - arm, y1, x1, y1, olw, false);
            addLine(over[6], blk(0.55f), x1, y1 - arm, x1, y1, olw, false);
            if (isGhost && strong && showVolume && u.spriteId <= 0) addSpawnMark(u.spawnX, u.spawnY);
        } else {
            if (showVolume) {
                if (u.imgW > 0 && u.imgH > 0) {
                    addRectStroke(over[0], tcol(strong ? 0.55f : 0.38f),
                                  u.spawnX - u.imgW * 0.5f, u.spawnY - u.imgH * 0.5f,
                                  u.spawnX + u.imgW * 0.5f, u.spawnY + u.imgH * 0.5f,
                                  strokePx * 1.2f, zoom);
                }
                addSpawnMark(u.spawnX, u.spawnY);
            }
            const float cap2 = std::max(base * 0.14f, 1.2f);
            float brightWS = strong ? ghostStrokePx : strokePx;
            brightWS = std::min(cap2, std::max(std::min(1.6f, cap2), brightWS));
            float darkWS3 = brightWS * 2.2f;
            darkWS3 = std::min(base * 0.32f, std::max(brightWS * 1.5f, darkWS3));
            const float eW = (darkWS3 * 0.5f) / zoom;
            addRectStroke(over[7], blk(0.85f), cellX - eW, cellY - eW,
                          cellX + tw + eW, cellY + th + eW, darkWS3, zoom);
            addRectStroke(over[8], tcol(strong ? 0.99f : 0.96f), cellX, cellY,
                          cellX + tw, cellY + th, brightWS, zoom);
            const float insetW = (brightWS * 0.5f) / zoom;
            const float l = cellX + insetW, t = cellY + insetW;
            const float r = cellX + tw - insetW, b = cellY + th - insetW;
            const float armW = std::max(2.5f, std::min(10.f, base * 0.30f)) / zoom;
            const float tickWS = std::max(brightWS * 1.3f, 2.f);
            const float tickDarkWS = std::max(tickWS * 1.9f, 2.5f);
            for (int pass = 0; pass < 2; pass++) {
                const float ww = (pass == 0 ? tickDarkWS : tickWS) / zoom;
                StageMap& sm = pass == 0 ? over[9] : over[10];
                const uint32_t col = pass == 0 ? blk(0.78f) : tcol(1.f);
                addLine(sm, col, l, t, l + armW, t, ww, true);
                addLine(sm, col, l, t, l, t + armW, ww, true);
                addLine(sm, col, r, t, r - armW, t, ww, true);
                addLine(sm, col, r, t, r, t + armW, ww, true);
                addLine(sm, col, l, b, l + armW, b, ww, true);
                addLine(sm, col, l, b, l, b - armW, ww, true);
                addLine(sm, col, r, b, r - armW, b, ww, true);
                addLine(sm, col, r, b, r, b - armW, ww, true);
            }
        }
    }

    auto flushStages = [&](std::array<StageMap, U_STAGES>& stages) {
        bool begun = false;
        for (auto& m : stages) {
            if (m.empty()) continue;
            if (!begun) {
                begun = true;
                glUseProgram(solidProg_);
                glUniform1f(suZoom_, v.zoom);
                glUniform2f(suPan_, v.panX, v.panY);
                glUniform2f(suInset_, v.inL, v.inT);
                glUniform2f(suScreen_, (float)v.vw, (float)v.vh);
                glEnable(GL_BLEND);
                glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
                glBindBuffer(GL_ARRAY_BUFFER, objVbo_);
                glEnableVertexAttribArray((GLuint)saPos_);
                glVertexAttribPointer((GLuint)saPos_, 2, GL_FLOAT, GL_FALSE, 0, (void*)0);
            }
            for (auto& kv : m) {
                if (kv.second.empty()) continue;
                const uint32_t c = kv.first;
                glUniform4f(suColor_,
                            (float)((c >> 16) & 255u) / 255.f,
                            (float)((c >> 8) & 255u) / 255.f,
                            (float)(c & 255u) / 255.f,
                            (float)((c >> 24) & 255u) / 255.f);
                glBufferData(GL_ARRAY_BUFFER, (GLsizeiptr)(kv.second.size() * sizeof(float)),
                             kv.second.data(), GL_DYNAMIC_DRAW);
                glDrawArrays(GL_TRIANGLES, 0, (GLsizei)(kv.second.size() / 2));
            }
            m.clear();
        }
        if (begun) glDisableVertexAttribArray((GLuint)saPos_);
    };
    auto flushStagesO = [&](std::array<StageMap, O_STAGES>& stages) {
        // 与 flushStages 同逻辑(模板化 lambda 参数数组长度不同)
        bool begun = false;
        for (auto& m : stages) {
            if (m.empty()) continue;
            if (!begun) {
                begun = true;
                glUseProgram(solidProg_);
                glUniform1f(suZoom_, v.zoom);
                glUniform2f(suPan_, v.panX, v.panY);
                glUniform2f(suInset_, v.inL, v.inT);
                glUniform2f(suScreen_, (float)v.vw, (float)v.vh);
                glEnable(GL_BLEND);
                glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
                glBindBuffer(GL_ARRAY_BUFFER, objVbo_);
                glEnableVertexAttribArray((GLuint)saPos_);
                glVertexAttribPointer((GLuint)saPos_, 2, GL_FLOAT, GL_FALSE, 0, (void*)0);
            }
            for (auto& kv : m) {
                if (kv.second.empty()) continue;
                const uint32_t c = kv.first;
                glUniform4f(suColor_,
                            (float)((c >> 16) & 255u) / 255.f,
                            (float)((c >> 8) & 255u) / 255.f,
                            (float)(c & 255u) / 255.f,
                            (float)((c >> 24) & 255u) / 255.f);
                glBufferData(GL_ARRAY_BUFFER, (GLsizeiptr)(kv.second.size() * sizeof(float)),
                             kv.second.data(), GL_DYNAMIC_DRAW);
                glDrawArrays(GL_TRIANGLES, 0, (GLsizei)(kv.second.size() / 2));
            }
            m.clear();
        }
        if (begun) glDisableVertexAttribArray((GLuint)saPos_);
    };

    flushStages(under);

    // ---------- 精灵 ----------
    bool spriteBegun = false;
    for (const auto& u : unitInsts_) {
        if (u.spriteId <= 0) continue;
        auto it = unitSprites_.find(u.spriteId);
        if (it == unitSprites_.end() || !it->second.tex) continue;
        const int iw = u.imgW > 0 ? u.imgW : it->second.w;
        const int ih = u.imgH > 0 ? u.imgH : it->second.h;
        if (iw <= 0 || ih <= 0) continue;
        float x0, y0, x1, y1;
        if (u.flags & MU_VOLUME) {
            x0 = u.spawnX - iw * 0.5f;
            y0 = u.spawnY - ih * 0.5f;
            x1 = u.spawnX + iw * 0.5f;
            y1 = u.spawnY + ih * 0.5f;
        } else {
            const float maxSideScreen = std::min((float)u.tileW * zoom, (float)u.tileH * zoom) * 0.9f;
            if (maxSideScreen < 1.f) continue;
            const float maxSideWorld = maxSideScreen / zoom;
            const float sc = std::min(maxSideWorld / (float)iw, maxSideWorld / (float)ih);
            const float dw = iw * sc, dh = ih * sc;
            x0 = u.cellX + ((float)u.tileW - dw) * 0.5f;
            y0 = u.cellY + ((float)u.tileH - dh) * 0.5f;
            x1 = x0 + dw;
            y1 = y0 + dh;
        }
        if (!spriteBegun) {
            spriteBegun = true;
            glUseProgram(markProg_);
            glUniform1f(muZoom_, v.zoom);
            glUniform2f(muPan_, v.panX, v.panY);
            glUniform2f(muInset_, v.inL, v.inT);
            glUniform2f(muScreen_, (float)v.vw, (float)v.vh);
            glUniform1i(muTex_, 0);
            glEnable(GL_BLEND);
            glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
            glBindBuffer(GL_ARRAY_BUFFER, markVbo_);
            glEnableVertexAttribArray((GLuint)maPos_);
            glVertexAttribPointer((GLuint)maPos_, 2, GL_FLOAT, GL_FALSE, 16, (void*)0);
            glEnableVertexAttribArray((GLuint)maUv_);
            glVertexAttribPointer((GLuint)maUv_, 2, GL_FLOAT, GL_FALSE, 16, (void*)8);
        }
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, it->second.tex);
        glUniform1f(muAlpha_, std::max(0.f, std::min(1.f, u.alpha)));
        const float verts[24] = {
            x0, y0, 0.f, 0.f,  x1, y0, 1.f, 0.f,  x1, y1, 1.f, 1.f,
            x0, y0, 0.f, 0.f,  x1, y1, 1.f, 1.f,  x0, y1, 0.f, 1.f
        };
        glBufferData(GL_ARRAY_BUFFER, sizeof(verts), verts, GL_DYNAMIC_DRAW);
        glDrawArrays(GL_TRIANGLES, 0, 6);
    }
    if (spriteBegun) {
        glDisableVertexAttribArray((GLuint)maPos_);
        glDisableVertexAttribArray((GLuint)maUv_);
        glBindTexture(GL_TEXTURE_2D, 0);
    }

    flushStagesO(over);
}

bool MapRenderer::draw(MapDoc& doc, const MapViewParams& v) {
    if (!ready_) init();
    if (!doc.wTiles || !doc.hTiles || doc.layerCount <= 0) return false;
    if (v.zoom <= 0.f || v.vw <= 0 || v.vh <= 0) return false;
    // 草稿地图视图: 渲染独立尺寸的草稿地图(单层), 不画当前地图内容
    const bool sv = doc.scratchView && doc.scratchW > 0 && doc.scratchH > 0;
    const int effW = sv ? doc.scratchW : doc.wTiles;
    const int effH = sv ? doc.scratchH : doc.hTiles;

    const float cx0 = (0.f - v.inL) / v.zoom + v.panX;
    const float cy0 = (0.f - v.inT) / v.zoom + v.panY;
    const float cx1 = ((float)v.vw - v.inL) / v.zoom + v.panX;
    const float cy1 = ((float)v.vh - v.inT) / v.zoom + v.panY;
    const float minX = std::min(cx0, cx1), maxX = std::max(cx0, cx1);
    const float minY = std::min(cy0, cy1), maxY = std::max(cy0, cy1);

    int tx0 = (int)std::floor(minX / (float)doc.tileW);
    int tx1 = (int)std::ceil(maxX / (float)doc.tileW) - 1;
    int ty0 = (int)std::floor(minY / (float)doc.tileH);
    int ty1 = (int)std::ceil(maxY / (float)doc.tileH) - 1;
    // 草稿空地图用自己的尺寸(可能比当前地图大/小), 保留未裁剪的可见 tile 范围给它用
    const int vtx0 = tx0, vtx1 = tx1, vty0 = ty0, vty1 = ty1;
    tx0 = std::max(0, std::min(tx0, effW - 1));
    tx1 = std::max(0, std::min(tx1, effW - 1));
    ty0 = std::max(0, std::min(ty0, effH - 1));
    ty1 = std::max(0, std::min(ty1, effH - 1));

    const int chx0 = tx0 / MapDoc::CHUNK, chx1 = tx1 / MapDoc::CHUNK;
    const int chy0 = ty0 / MapDoc::CHUNK, chy1 = ty1 / MapDoc::CHUNK;

    // 地图场景: 纯色背景(无棋盘格) + 地图边界, 与画布背景相互独立
    auto solidBegin = [&]() {
        glUseProgram(solidProg_);
        glUniform1f(suZoom_, v.zoom);
        glUniform2f(suPan_, v.panX, v.panY);
        glUniform2f(suInset_, v.inL, v.inT);
        glUniform2f(suScreen_, (float)v.vw, (float)v.vh);
        glEnable(GL_BLEND);
        glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
        glBindBuffer(GL_ARRAY_BUFFER, objVbo_);
        glEnableVertexAttribArray((GLuint)saPos_);
        glVertexAttribPointer((GLuint)saPos_, 2, GL_FLOAT, GL_FALSE, 0, (void*)0);
    };
    auto solidQuad = [&](float x0, float y0, float x1, float y1, uint32_t c) {
        const float q[12] = {x0,y0, x1,y0, x1,y1, x0,y0, x1,y1, x0,y1};
        glBufferData(GL_ARRAY_BUFFER, sizeof(q), q, GL_DYNAMIC_DRAW);
        glUniform4f(suColor_,
                    (float)((c >> 16) & 0xFF) / 255.f,
                    (float)((c >> 8) & 0xFF) / 255.f,
                    (float)(c & 0xFF) / 255.f,
                    (float)((c >> 24) & 0xFF) / 255.f);
        glDrawArrays(GL_TRIANGLES, 0, 6);
    };
    auto colF = [](uint32_t c, float a, float out[4]) {
        out[0] = (float)((c >> 16) & 0xFF) / 255.f;
        out[1] = (float)((c >> 8) & 0xFF) / 255.f;
        out[2] = (float)(c & 0xFF) / 255.f;
        out[3] = a;
    };
    // mode 0=棋盘格 1=网格线; 单 quad + 片元程序, 大图也不产生每格几何
    auto patDraw = [&](int mode, float mw, float mh, float cell,
                       uint32_t ca, uint32_t cb,
                       uint32_t gc, float ga, float lineW) {
        glUseProgram(patProg_);
        glUniform1f(puZoom_, v.zoom);
        glUniform2f(puPan_, v.panX, v.panY);
        glUniform2f(puInset_, v.inL, v.inT);
        glUniform2f(puScreen_, (float)v.vw, (float)v.vh);
        glUniform4f(puRect_, 0.f, 0.f, mw, mh);
        glUniform1i(puMode_, mode);
        glUniform1f(puCell_, cell);
        glUniform2f(puTileWH_, (float)doc.tileW, (float)doc.tileH);
        float c4[4];
        colF(ca, 1.f, c4); glUniform4f(puColA_, c4[0], c4[1], c4[2], c4[3]);
        colF(cb, 1.f, c4); glUniform4f(puColB_, c4[0], c4[1], c4[2], c4[3]);
        colF(gc, ga, c4); glUniform4f(puGColor_, c4[0], c4[1], c4[2], c4[3]);
        glUniform1f(puGLine_, lineW);
        glEnable(GL_BLEND);
        glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
        glBindBuffer(GL_ARRAY_BUFFER, quadVbo_);
        glEnableVertexAttribArray((GLuint)paPos_);
        glVertexAttribPointer((GLuint)paPos_, 2, GL_FLOAT, GL_FALSE, 0, (void*)0);
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
        glDisableVertexAttribArray((GLuint)paPos_);
    };
    solidBegin();
    solidQuad(minX - 2.f, minY - 2.f, maxX + 2.f, maxY + 2.f, v.bgColor | 0xFF000000u);
    if (v.borderOn) {
        const float mw = (float)effW * (float)doc.tileW;
        const float mh = (float)effH * (float)doc.tileH;
        const float t = 2.0f / v.zoom;   // 屏幕上 2px 的地图边界
        solidQuad(0.f, -t, mw, 0.f, v.borderColor);
        solidQuad(0.f, mh, mw, mh + t, v.borderColor);
        solidQuad(-t, 0.f, 0.f, mh, v.borderColor);
        solidQuad(mw, 0.f, mw + t, mh, v.borderColor);
    }
    glDisableVertexAttribArray((GLuint)saPos_);

    const float mapW = (float)effW * (float)doc.tileW;
    const float mapH = (float)effH * (float)doc.tileH;
    if (v.chkOn) {
        patDraw(0, mapW, mapH, (float)std::max(1, v.chkCell),
                v.chkA, v.chkB, v.gridColor, 0.f, 1.f);
    }

    // 背景板: 棋盘/底色之上、地块/网格之下(此前被 solidQuad 底色整屏盖住导致地图里看不到)
    if (v.bgPlateOn && v.bgPlateTex && v.bgPlateW > 0.5f && v.bgPlateH > 0.5f &&
        v.bgPlateOpacity > 0.001f) {
        // 与画布一致裁剪在地图边界 0..mapW / 0..mapH 内, 并同步换算 UV
        const float x0 = v.bgPlateX, y0 = v.bgPlateY;
        const float x1 = x0 + v.bgPlateW, y1 = y0 + v.bgPlateH;
        const float rx0 = std::max(x0, 0.f), ry0 = std::max(y0, 0.f);
        const float rx1 = std::min(x1, mapW), ry1 = std::min(y1, mapH);
        if (rx1 > rx0 && ry1 > ry0) {
            const float u0 = (rx0 - x0) / v.bgPlateW, u1 = (rx1 - x0) / v.bgPlateW;
            const float v0 = (ry0 - y0) / v.bgPlateH, v1 = (ry1 - y0) / v.bgPlateH;
            const float verts[24] = {
                rx0, ry0, u0, v0,  rx1, ry0, u1, v0,  rx1, ry1, u1, v1,
                rx0, ry0, u0, v0,  rx1, ry1, u1, v1,  rx0, ry1, u0, v1
            };
            glUseProgram(markProg_);
            glUniform1f(muZoom_, v.zoom);
            glUniform2f(muPan_, v.panX, v.panY);
            glUniform2f(muInset_, v.inL, v.inT);
            glUniform2f(muScreen_, (float)v.vw, (float)v.vh);
            glUniform1i(muTex_, 0);
            glUniform1f(muAlpha_, std::max(0.f, std::min(1.f, v.bgPlateOpacity)));
            glActiveTexture(GL_TEXTURE0);
            glBindTexture(GL_TEXTURE_2D, v.bgPlateTex);
            glEnable(GL_BLEND);
            glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
            glBindBuffer(GL_ARRAY_BUFFER, markVbo_);
            glBufferData(GL_ARRAY_BUFFER, sizeof(verts), verts, GL_DYNAMIC_DRAW);
            glEnableVertexAttribArray((GLuint)maPos_);
            glVertexAttribPointer((GLuint)maPos_, 2, GL_FLOAT, GL_FALSE, 16, (void*)0);
            glEnableVertexAttribArray((GLuint)maUv_);
            glVertexAttribPointer((GLuint)maUv_, 2, GL_FLOAT, GL_FALSE, 16, (void*)8);
            glDrawArrays(GL_TRIANGLES, 0, 6);
            glDisableVertexAttribArray((GLuint)maPos_);
            glDisableVertexAttribArray((GLuint)maUv_);
            glBindTexture(GL_TEXTURE_2D, 0);
        }
    }

    if (doc.atlasRev != atlasRev_ || !atlasTex_) uploadAtlas(doc, &atlasTex_, &atlasW_, &atlasH_, &atlasRev_);
    if (!atlasTex_ || atlasW_ <= 0 || atlasH_ <= 0) return false;
    if (tx0 > tx1 || ty0 > ty1) return false;

    auto beginTex = [&]() {
        glUseProgram(prog_);
        glUniform1f(uZoom_, v.zoom);
        glUniform2f(uPan_, v.panX, v.panY);
        glUniform2f(uInset_, v.inL, v.inT);
        glUniform2f(uScreen_, (float)v.vw, (float)v.vh);
        glUniform2f(uTileWH_, (float)doc.tileW, (float)doc.tileH);
        glUniform1ui(uCols_, (GLuint)std::max(1, doc.tsCols));
        glUniform2f(uAtlas_, (float)atlasW_, (float)atlasH_);
        glUniform1f(uMargin_, (float)doc.tsMargin);
        glUniform1f(uSpacing_, (float)doc.tsSpacing);
        glUniform1i(uTex_, 0);
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D, atlasTex_);
        glEnable(GL_BLEND);
        glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
        glDisable(GL_DEPTH_TEST);
        glDisable(GL_CULL_FACE);
        glBindBuffer(GL_ARRAY_BUFFER, quadVbo_);
        glEnableVertexAttribArray((GLuint)aPos_);
        glVertexAttribPointer((GLuint)aPos_, 2, GL_FLOAT, GL_FALSE, 0, (void*)0);
        glVertexAttribDivisor((GLuint)aPos_, 0);
    };
    beginTex();

    int rebuildBudget = 96;
    bool moreDirty = false;
    const int cw = doc.tsCols, ch = doc.tsRows;
    const bool hasAtlas = cw > 0 && ch > 0;
    if (!sv) for (int l = 0; l < doc.layerCount; l++) {
        if (v.layerViewMode == 1 && l > doc.activeLayer) continue;
        if (v.layerViewMode == 2 && l != doc.activeLayer) continue;
        MapDoc::Layer& lay = doc.layers[(size_t)l];
        if (!lay.visible || lay.opacity <= 0.001f) continue;
        glUniform1f(uAlpha_, std::max(0.f, std::min(1.f, lay.opacity)));
        for (int cy = chy0; cy <= chy1; cy++) {
            for (int cx = chx0; cx <= chx1; cx++) {
                const uint64_t ck = MapDoc::chunkKey(cx, cy);
                auto itc = lay.chunks.find(ck);
                if (itc == lay.chunks.end()) continue;
                const uint64_t lk = MapDoc::layerChunkKey(l, cx, cy);
                ChunkBuf& cb = chunkBufs_[lk];
                const bool dirty = doc.dirtyChunks.find(lk) != doc.dirtyChunks.end();
                if (dirty) {
                    if (rebuildBudget <= 0) {
                        moreDirty = true;
                        continue;
                    }
                    rebuildBudget--;
                    doc.dirtyChunks.erase(lk);
                    inst_.clear();
                    inst_.reserve(MapDoc::CHUNK_TILES / 2);
                    const std::vector<uint32_t>& tiles = itc->second;
                    for (int ty = 0; ty < MapDoc::CHUNK; ty++) {
                        const int gy = cy * MapDoc::CHUNK + ty;
                        if (gy >= doc.hTiles) break;
                        for (int tx = 0; tx < MapDoc::CHUNK; tx++) {
                            const int gx = cx * MapDoc::CHUNK + tx;
                            if (gx >= doc.wTiles) break;
                            const uint32_t id = tiles[(size_t)ty * MapDoc::CHUNK + tx];
                            if (!id || !hasAtlas) continue;
                            const uint32_t li = id - 1u;
                            if (li >= (uint32_t)cw * (uint32_t)ch) continue;
                            inst_.push_back({(uint16_t)gx, (uint16_t)gy, id});
                        }
                    }
                    const int count = (int)inst_.size();
                    if (count > 0) {
                        if (!cb.vbo) glGenBuffers(1, &cb.vbo);
                        glBindBuffer(GL_ARRAY_BUFFER, cb.vbo);
                        glBufferData(GL_ARRAY_BUFFER, (GLsizeiptr)(inst_.size() * sizeof(TileInst)),
                                     inst_.data(), GL_STATIC_DRAW);
                        cb.count = count;
                    } else {
                        if (cb.vbo) {
                            glDeleteBuffers(1, &cb.vbo);
                            cb.vbo = 0;
                        }
                        cb.count = 0;
                    }
                }
                if (cb.vbo && cb.count > 0) {
                    glBindBuffer(GL_ARRAY_BUFFER, cb.vbo);
                    glEnableVertexAttribArray((GLuint)aXY_);
                    glVertexAttribIPointer((GLuint)aXY_, 2, GL_UNSIGNED_SHORT, sizeof(TileInst), (void*)0);
                    glVertexAttribDivisor((GLuint)aXY_, 1);
                    glEnableVertexAttribArray((GLuint)aId_);
                    glVertexAttribIPointer((GLuint)aId_, 1, GL_UNSIGNED_INT, sizeof(TileInst), (void*)4);
                    glVertexAttribDivisor((GLuint)aId_, 1);
                    glDrawArraysInstanced(GL_TRIANGLE_STRIP, 0, 4, cb.count);
                }
            }
        }
    }
    // ---- 草稿地图视图(独立尺寸): 当前层 + 组装块分层叠加(只读 EPS 层) ----
    if (sv) {
        auto drawScratchLayer = [&](const std::unordered_map<uint64_t, std::vector<uint32_t>>& chunks,
                                    int lw, int lh, int layerKey) {
            if (lw <= 0 || lh <= 0) return;
            glUniform1f(uAlpha_, 1.f);
            const int stx0 = std::max(0, vtx0);
            const int stx1 = std::min(std::min(lw - 1, doc.scratchW - 1), vtx1);
            const int sty0 = std::max(0, vty0);
            const int sty1 = std::min(std::min(lh - 1, doc.scratchH - 1), vty1);
            if (stx0 > stx1 || sty0 > sty1) return;
            for (int cy = sty0 / MapDoc::CHUNK; cy <= sty1 / MapDoc::CHUNK; cy++) {
                for (int cx = stx0 / MapDoc::CHUNK; cx <= stx1 / MapDoc::CHUNK; cx++) {
                    const uint64_t ck = MapDoc::chunkKey(cx, cy);
                    auto itc = chunks.find(ck);
                    if (itc == chunks.end()) continue;
                    const uint64_t lk = MapDoc::layerChunkKey(layerKey, cx, cy);
                    ChunkBuf& cb = chunkBufs_[lk];
                    const bool dirty = doc.dirtyChunks.find(lk) != doc.dirtyChunks.end();
                    if (dirty) {
                        if (rebuildBudget <= 0) {
                            moreDirty = true;
                        } else {
                            rebuildBudget--;
                            doc.dirtyChunks.erase(lk);
                            inst_.clear();
                            inst_.reserve(MapDoc::CHUNK_TILES / 2);
                            const std::vector<uint32_t>& tiles = itc->second;
                            for (int ty = 0; ty < MapDoc::CHUNK; ty++) {
                                const int gy = cy * MapDoc::CHUNK + ty;
                                if (gy >= lh) break;
                                for (int tx = 0; tx < MapDoc::CHUNK; tx++) {
                                    const int gx = cx * MapDoc::CHUNK + tx;
                                    if (gx >= lw) break;
                                    const uint32_t id = tiles[(size_t)ty * MapDoc::CHUNK + tx];
                                    if (!id || !hasAtlas) continue;
                                    const uint32_t li = id - 1u;
                                    if (li >= (uint32_t)cw * (uint32_t)ch) continue;
                                    inst_.push_back({(uint16_t)gx, (uint16_t)gy, id});
                                }
                            }
                            const int count = (int)inst_.size();
                            if (count > 0) {
                                if (!cb.vbo) glGenBuffers(1, &cb.vbo);
                                glBindBuffer(GL_ARRAY_BUFFER, cb.vbo);
                                glBufferData(GL_ARRAY_BUFFER, (GLsizeiptr)(inst_.size() * sizeof(TileInst)),
                                             inst_.data(), GL_STATIC_DRAW);
                                cb.count = count;
                            } else {
                                if (cb.vbo) {
                                    glDeleteBuffers(1, &cb.vbo);
                                    cb.vbo = 0;
                                }
                                cb.count = 0;
                            }
                        }
                    }
                    if (cb.vbo && cb.count > 0) {
                        glBindBuffer(GL_ARRAY_BUFFER, cb.vbo);
                        glEnableVertexAttribArray((GLuint)aXY_);
                        glVertexAttribIPointer((GLuint)aXY_, 2, GL_UNSIGNED_SHORT, sizeof(TileInst), (void*)0);
                        glVertexAttribDivisor((GLuint)aXY_, 1);
                        glEnableVertexAttribArray((GLuint)aId_);
                        glVertexAttribIPointer((GLuint)aId_, 1, GL_UNSIGNED_INT, sizeof(TileInst), (void*)4);
                        glVertexAttribDivisor((GLuint)aId_, 1);
                        glDrawArraysInstanced(GL_TRIANGLE_STRIP, 0, 4, cb.count);
                    }
                }
            }
        };
        // 下方叠加层(bottom→top) -> 当前活动层 -> 上方叠加层(bottom→top)
        for (size_t i = 0; i < doc.scratchBelow.size(); i++)
            drawScratchLayer(doc.scratchBelow[i].chunks, doc.scratchBelow[i].w,
                             doc.scratchBelow[i].h, 120 + (int)i);
        drawScratchLayer(doc.scratch.chunks, doc.scratchW, doc.scratchH, MapDoc::SCRATCH_LAYER);
        for (size_t i = 0; i < doc.scratchAbove.size(); i++)
            drawScratchLayer(doc.scratchAbove[i].chunks, doc.scratchAbove[i].w,
                             doc.scratchAbove[i].h, 160 + (int)i);
        glDisableVertexAttribArray((GLuint)aXY_);
        glDisableVertexAttribArray((GLuint)aId_);
        glVertexAttribDivisor((GLuint)aXY_, 0);
        glVertexAttribDivisor((GLuint)aId_, 0);
    }
    glDisableVertexAttribArray((GLuint)aPos_);
    glDisableVertexAttribArray((GLuint)aXY_);
    glDisableVertexAttribArray((GLuint)aId_);
    glVertexAttribDivisor((GLuint)aXY_, 0);
    glVertexAttribDivisor((GLuint)aId_, 0);

    if (v.gridCustomOn) {
        patDraw(2, mapW, mapH, (float)std::max(1, v.gridCell), 0xFF000000u, 0xFFFFFFFFu,
                v.gridColor, std::max(0.f, std::min(1.f, v.gridAlpha)),
                std::max(0.5f, v.gridLineW));
    }
    if (v.gridOn) {
        patDraw(1, mapW, mapH, 1.f, 0xFF000000u, 0xFFFFFFFFu,
                v.gridColor, std::max(0.f, std::min(1.f, v.gridAlpha)),
                std::max(0.5f, v.gridLineW));
    }

    // ---- 平铺化: 当前启用平铺对象的角色颜色+方向图形标记 ----
    // 与地图同一帧同一相机矩阵绘制, 平移/缩放不甩尾.
    if (sv && v.tilingMarksOn && markTex_ && markTexW_ > 0 && markTexH_ > 0 &&
        doc.scratchW > 0 && doc.scratchH > 0) {
        const int stx0 = std::max(0, vtx0), stx1 = std::min(doc.scratchW - 1, vtx1);
        const int sty0 = std::max(0, vty0), sty1 = std::min(doc.scratchH - 1, vty1);
        if (stx0 <= stx1 && sty0 <= sty1) {
            auto roleOf = [&](uint32_t id) -> int {
                if (!id) return -1;
                for (int i = 0; i < 13; i++)
                    if ((v.tilingRoleMask & (1u << i)) && v.tilingRoleIds[i] == id) return i;
                return -1;
            };
            static const uint32_t kRoleColors[13] = {
                0x43A047u,
                0x2196F3u, 0x2196F3u, 0x2196F3u, 0x2196F3u,
                0xFF9800u, 0xFF9800u, 0xFF9800u, 0xFF9800u,
                0xE040FBu, 0xE040FBu, 0xE040FBu, 0xE040FBu
            };
            std::vector<float> roleVerts[13];
            std::vector<float> iconVerts;
            iconVerts.reserve(1024 * 24);
            const bool drawIcons = ((float)std::min(doc.tileW, doc.tileH) * v.zoom >= 11.f);
            for (int cy = sty0 / MapDoc::CHUNK; cy <= sty1 / MapDoc::CHUNK; cy++) {
                for (int cx = stx0 / MapDoc::CHUNK; cx <= stx1 / MapDoc::CHUNK; cx++) {
                    auto itc = doc.scratch.chunks.find(MapDoc::chunkKey(cx, cy));
                    if (itc == doc.scratch.chunks.end()) continue;
                    const auto& tiles = itc->second;
                    const int y0 = std::max(sty0, cy * MapDoc::CHUNK);
                    const int y1 = std::min(sty1, cy * MapDoc::CHUNK + MapDoc::CHUNK - 1);
                    const int x0 = std::max(stx0, cx * MapDoc::CHUNK);
                    const int x1 = std::min(stx1, cx * MapDoc::CHUNK + MapDoc::CHUNK - 1);
                    for (int gy = y0; gy <= y1; gy++) {
                        for (int gx = x0; gx <= x1; gx++) {
                            const uint32_t id = tiles[(size_t)(gy - cy * MapDoc::CHUNK) * MapDoc::CHUNK +
                                                      (size_t)(gx - cx * MapDoc::CHUNK)];
                            const int role = roleOf(id);
                            if (role < 0) continue;
                            const float wx0 = (float)gx * (float)doc.tileW;
                            const float wy0 = (float)gy * (float)doc.tileH;
                            const float wx1 = wx0 + (float)doc.tileW;
                            const float wy1 = wy0 + (float)doc.tileH;
                            auto& vv = roleVerts[role];
                            vv.insert(vv.end(), {wx0, wy0, wx1, wy0, wx1, wy1, wx0, wy0, wx1, wy1, wx0, wy1});
                            if (drawIcons) {
                                const int ac = role % 4, ar = role / 4;
                                const float u0 = ((float)ac + 0.03f) / 4.f;
                                const float u1 = ((float)ac + 0.97f) / 4.f;
                                const float v0 = ((float)ar + 0.03f) / 4.f;
                                const float v1 = ((float)ar + 0.97f) / 4.f;
                                const float side = (float)std::min(doc.tileW, doc.tileH) * 0.78f;
                                const float cxp = ((float)gx + 0.5f) * (float)doc.tileW;
                                const float cyp = ((float)gy + 0.5f) * (float)doc.tileH;
                                const float sx0 = cxp - side * 0.5f, sy0 = cyp - side * 0.5f;
                                const float sx1 = cxp + side * 0.5f, sy1 = cyp + side * 0.5f;
                                iconVerts.insert(iconVerts.end(), {
                                    sx0, sy0, u0, v0, sx1, sy0, u1, v0, sx1, sy1, u1, v1,
                                    sx0, sy0, u0, v0, sx1, sy1, u1, v1, sx0, sy1, u0, v1
                                });
                            }
                        }
                    }
                }
            }
            bool anyFill = false;
            for (int r = 0; r < 13; r++) if (!roleVerts[r].empty()) { anyFill = true; break; }
            if (anyFill) {
                glUseProgram(solidProg_);
                glUniform1f(suZoom_, v.zoom);
                glUniform2f(suPan_, v.panX, v.panY);
                glUniform2f(suInset_, v.inL, v.inT);
                glUniform2f(suScreen_, (float)v.vw, (float)v.vh);
                glEnable(GL_BLEND);
                glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
                glBindBuffer(GL_ARRAY_BUFFER, objVbo_);
                glEnableVertexAttribArray((GLuint)saPos_);
                glVertexAttribPointer((GLuint)saPos_, 2, GL_FLOAT, GL_FALSE, 0, (void*)0);
                for (int r = 0; r < 13; r++) {
                    const auto& vv = roleVerts[r];
                    if (vv.empty()) continue;
                    const uint32_t c = kRoleColors[r];
                    glUniform4f(suColor_,
                                (float)((c >> 16) & 0xFF) / 255.f,
                                (float)((c >> 8) & 0xFF) / 255.f,
                                (float)(c & 0xFF) / 255.f,
                                0.40f);
                    glBufferData(GL_ARRAY_BUFFER, (GLsizeiptr)(vv.size() * sizeof(float)),
                                 vv.data(), GL_DYNAMIC_DRAW);
                    glDrawArrays(GL_TRIANGLES, 0, (GLsizei)(vv.size() / 2));
                }
                glDisableVertexAttribArray((GLuint)saPos_);
            }
            if (!iconVerts.empty() && markProg_ && markVbo_) {
                glUseProgram(markProg_);
                glUniform1f(muZoom_, v.zoom);
                glUniform2f(muPan_, v.panX, v.panY);
                glUniform2f(muInset_, v.inL, v.inT);
                glUniform2f(muScreen_, (float)v.vw, (float)v.vh);
                glUniform1i(muTex_, 0);
                glUniform1f(muAlpha_, 1.f);
                glActiveTexture(GL_TEXTURE0);
                glBindTexture(GL_TEXTURE_2D, markTex_);
                glEnable(GL_BLEND);
                glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
                glBindBuffer(GL_ARRAY_BUFFER, markVbo_);
                glBufferData(GL_ARRAY_BUFFER, (GLsizeiptr)(iconVerts.size() * sizeof(float)),
                             iconVerts.data(), GL_DYNAMIC_DRAW);
                glEnableVertexAttribArray((GLuint)maPos_);
                glVertexAttribPointer((GLuint)maPos_, 2, GL_FLOAT, GL_FALSE, 16, (void*)0);
                glEnableVertexAttribArray((GLuint)maUv_);
                glVertexAttribPointer((GLuint)maUv_, 2, GL_FLOAT, GL_FALSE, 16, (void*)8);
                glDrawArrays(GL_TRIANGLES, 0, (GLsizei)(iconVerts.size() / 4));
                glDisableVertexAttribArray((GLuint)maPos_);
                glDisableVertexAttribArray((GLuint)maUv_);
                glBindTexture(GL_TEXTURE_2D, 0);
            }
        }
    }

    // 触发器/对象层: 半透明矩形 + 描边(按层不透明度)
    // 触发器选择锁定(id>0)时: 除锁定目标外的其它触发器灰色显示, 锁定目标保持高亮橙色
    std::vector<float> fill, line, gfill, gline;
    bool solidReady = false;
    if (!sv) for (int l = 0; l < doc.layerCount; l++) {
        const MapDoc::Layer& lay = doc.layers[(size_t)l];
        if (lay.type != 1 || !lay.visible || lay.opacity <= 0.001f) continue;
        // 触发器/对象层只在切换到该层时显示区域位置(编辑地块层时不显示触发器框)
        if (l != doc.activeLayer) continue;
        fill.clear();
        line.clear();
        gfill.clear();
        gline.clear();
        for (const auto& o : lay.objects) {
            const float x0 = (float)o.x / 1000.f * (float)doc.tileW;
            const float y0 = (float)o.y / 1000.f * (float)doc.tileH;
            const float x1 = (float)(o.x + o.w) / 1000.f * (float)doc.tileW;
            const float y1 = (float)(o.y + o.h) / 1000.f * (float)doc.tileH;
            const bool grayed = v.trigLockId > 0 &&
                                !(l == v.trigLockLayer && o.id == v.trigLockId);
            auto& f = grayed ? gfill : fill;
            auto& ln = grayed ? gline : line;
            f.insert(f.end(), {x0,y0, x1,y0, x1,y1, x0,y0, x1,y1, x0,y1});
            ln.insert(ln.end(), {x0,y0, x1,y0, x1,y0, x1,y1, x1,y1, x0,y1, x0,y1, x0,y0});
        }
        if (fill.empty() && gfill.empty()) continue;
        if (!solidReady) {
            glUseProgram(solidProg_);
            glUniform1f(suZoom_, v.zoom);
            glUniform2f(suPan_, v.panX, v.panY);
            glUniform2f(suInset_, v.inL, v.inT);
            glUniform2f(suScreen_, (float)v.vw, (float)v.vh);
            glEnable(GL_BLEND);
            glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
            glBindBuffer(GL_ARRAY_BUFFER, objVbo_);
            glEnableVertexAttribArray((GLuint)saPos_);
            glVertexAttribPointer((GLuint)saPos_, 2, GL_FLOAT, GL_FALSE, 0, (void*)0);
            solidReady = true;
        }
        const float a = std::max(0.f, std::min(1.f, lay.opacity));
        if (!gfill.empty()) {
            glBufferData(GL_ARRAY_BUFFER, (GLsizeiptr)(gfill.size() * sizeof(float)), gfill.data(), GL_DYNAMIC_DRAW);
            glUniform4f(suColor_, 0.62f, 0.66f, 0.72f, 0.14f * a);
            glDrawArrays(GL_TRIANGLES, 0, (GLsizei)(gfill.size() / 2));
            glBufferData(GL_ARRAY_BUFFER, (GLsizeiptr)(gline.size() * sizeof(float)), gline.data(), GL_DYNAMIC_DRAW);
            glUniform4f(suColor_, 0.68f, 0.72f, 0.78f, 0.68f * a);
            glDrawArrays(GL_LINES, 0, (GLsizei)(gline.size() / 2));
        }
        if (!fill.empty()) {
            glBufferData(GL_ARRAY_BUFFER, (GLsizeiptr)(fill.size() * sizeof(float)), fill.data(), GL_DYNAMIC_DRAW);
            glUniform4f(suColor_, 1.f, 0.62f, 0.12f, 0.20f * a);
            glDrawArrays(GL_TRIANGLES, 0, (GLsizei)(fill.size() / 2));
            glBufferData(GL_ARRAY_BUFFER, (GLsizeiptr)(line.size() * sizeof(float)), line.data(), GL_DYNAMIC_DRAW);
            glUniform4f(suColor_, 1.f, 0.72f, 0.25f, 0.95f * a);
            glDrawArrays(GL_LINES, 0, (GLsizei)(line.size() / 2));
        }
    }
    // 选中触发器: 在全部对象之上再描一遍脉冲高亮(白↔橙), 便于定位当前选中(仅当前触发层)
    if (solidReady && v.selId > 0 && v.selLayer >= 0 && v.selLayer < doc.layerCount &&
        v.selLayer == doc.activeLayer) {
        const MapDoc::Layer& slay = doc.layers[(size_t)v.selLayer];
        const MapDoc::MapObject* so = nullptr;
        if (slay.type == 1 && slay.visible && !slay.locked)
        for (const auto& o : slay.objects) {
            if (o.id == v.selId) { so = &o; break; }
        }
        if (so) {
            const float x0 = (float)so->x / 1000.f * (float)doc.tileW;
            const float y0 = (float)so->y / 1000.f * (float)doc.tileH;
            const float x1 = (float)(so->x + so->w) / 1000.f * (float)doc.tileW;
            const float y1 = (float)(so->y + so->h) / 1000.f * (float)doc.tileH;
            const float pulse = std::max(0.f, std::min(1.f, v.selPulse));
            std::vector<float> sf = {x0,y0, x1,y0, x1,y1, x0,y0, x1,y1, x0,y1};
            std::vector<float> sl = {x0,y0, x1,y0, x1,y0, x1,y1, x1,y1, x0,y1, x0,y1, x0,y0};
            glBufferData(GL_ARRAY_BUFFER, (GLsizeiptr)(sf.size() * sizeof(float)), sf.data(), GL_DYNAMIC_DRAW);
            glUniform4f(suColor_, 1.f, 0.95f, 0.75f, 0.10f + 0.22f * pulse);
            glDrawArrays(GL_TRIANGLES, 0, (GLsizei)(sf.size() / 2));
            glBufferData(GL_ARRAY_BUFFER, (GLsizeiptr)(sl.size() * sizeof(float)), sl.data(), GL_DYNAMIC_DRAW);
            // 线色白↔橙脉冲, 保证在任意底色上都看得见
            glUniform4f(suColor_, 1.f, 0.55f + 0.40f * pulse, 0.20f + 0.65f * pulse,
                        0.55f + 0.45f * pulse);
            glDrawArrays(GL_LINES, 0, (GLsizei)(sl.size() / 2));
            // 8 个缩放手柄(四角+四边中点), 保持屏幕尺寸约 13px, 不随缩放变粗;
            // 对象在屏幕上太小时手柄会挤成一团, 不画(此时仍可整体拖动)
            const float hs = 6.5f / std::max(0.02f, v.zoom);
            if ((x1 - x0) * v.zoom >= 36.f && (y1 - y0) * v.zoom >= 36.f) {
                const float hx[3] = {x0, (x0 + x1) * 0.5f, x1};
                const float hy[3] = {y0, (y0 + y1) * 0.5f, y1};
                std::vector<float> hf;
                hf.reserve(8 * 12);
                for (int iy = 0; iy < 3; iy++) {
                    for (int ix = 0; ix < 3; ix++) {
                        if (ix == 1 && iy == 1) continue;   // 中心不放手柄
                        const float cx = hx[ix], cy = hy[iy];
                        const float a0 = cx - hs, b0 = cy - hs, a1 = cx + hs, b1 = cy + hs;
                        hf.insert(hf.end(), {a0,b0, a1,b0, a1,b1, a0,b0, a1,b1, a0,b1});
                    }
                }
                glBufferData(GL_ARRAY_BUFFER, (GLsizeiptr)(hf.size() * sizeof(float)), hf.data(), GL_DYNAMIC_DRAW);
                glUniform4f(suColor_, 1.f, 1.f, 1.f, 0.55f + 0.40f * pulse);
                glDrawArrays(GL_TRIANGLES, 0, (GLsizei)(hf.size() / 2));
            }
        }
    }
    if (solidReady) glDisableVertexAttribArray((GLuint)saPos_);
    if (!sv) drawUnitOverlay(v);
    glDisable(GL_BLEND);
    glBindTexture(GL_TEXTURE_2D, 0);
    return moreDirty;
}

} // namespace endpix
