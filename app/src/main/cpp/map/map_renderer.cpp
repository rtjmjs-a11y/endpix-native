#include "map_renderer.h"
#include <algorithm>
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
    "in vec2 vUv;\n"
    "out vec4 o;\n"
    "void main(){ o = texture(uTex, vUv); }\n";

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
    glGenBuffers(1, &quadVbo_);
    const float quad[8] = {0.f, 0.f, 1.f, 0.f, 0.f, 1.f, 1.f, 1.f};
    glBindBuffer(GL_ARRAY_BUFFER, quadVbo_);
    glBufferData(GL_ARRAY_BUFFER, sizeof(quad), quad, GL_STATIC_DRAW);
    ready_ = true;
    MAP_LOGI("map renderer init");
}

void MapRenderer::shutdown() {
    for (auto& kv : chunkBufs_)
        if (kv.second.vbo) glDeleteBuffers(1, &kv.second.vbo);
    chunkBufs_.clear();
    if (quadVbo_) { glDeleteBuffers(1, &quadVbo_); quadVbo_ = 0; }
    if (atlasTex_) { glDeleteTextures(1, &atlasTex_); atlasTex_ = 0; }
    if (prog_) { glDeleteProgram(prog_); prog_ = 0; }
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

bool MapRenderer::draw(MapDoc& doc, const MapViewParams& v) {
    if (!ready_) init();
    if (!doc.wTiles || !doc.hTiles || doc.layerCount <= 0) return false;
    if (doc.atlasRev != atlasRev_ || !atlasTex_) uploadAtlas(doc, &atlasTex_, &atlasW_, &atlasH_, &atlasRev_);
    if (!atlasTex_ || atlasW_ <= 0 || atlasH_ <= 0) return false;
    if (v.zoom <= 0.f || v.vw <= 0 || v.vh <= 0) return false;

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
    tx0 = std::max(0, std::min(tx0, doc.wTiles - 1));
    tx1 = std::max(0, std::min(tx1, doc.wTiles - 1));
    ty0 = std::max(0, std::min(ty0, doc.hTiles - 1));
    ty1 = std::max(0, std::min(ty1, doc.hTiles - 1));
    if (tx0 > tx1 || ty0 > ty1) return false;

    const int chx0 = tx0 / MapDoc::CHUNK, chx1 = tx1 / MapDoc::CHUNK;
    const int chy0 = ty0 / MapDoc::CHUNK, chy1 = ty1 / MapDoc::CHUNK;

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

    int rebuildBudget = 96;
    bool moreDirty = false;
    const int cw = doc.tsCols, ch = doc.tsRows;
    const bool hasAtlas = cw > 0 && ch > 0;
    for (int l = 0; l < doc.layerCount; l++) {
        MapDoc::Layer& lay = doc.layers[(size_t)l];
        if (!lay.visible || lay.opacity <= 0.001f) continue;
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
    glDisableVertexAttribArray((GLuint)aPos_);
    glDisableVertexAttribArray((GLuint)aXY_);
    glDisableVertexAttribArray((GLuint)aId_);
    glVertexAttribDivisor((GLuint)aXY_, 0);
    glVertexAttribDivisor((GLuint)aId_, 0);
    glDisable(GL_BLEND);
    glBindTexture(GL_TEXTURE_2D, 0);
    return moreDirty;
}

} // namespace endpix
