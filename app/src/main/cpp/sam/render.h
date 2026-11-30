#ifndef RENDER_H
#define RENDER_H

void Render();
void SetMouthThroat(unsigned char mouth, unsigned char throat);

// endpix: 逐帧音高轮廓(声调近似). mode 0=无, 1=从 A 线性到 B, 2=从 A 经 B 到 C.
// 单位是音高周期(采样数), 正值=降低基频.
extern unsigned char pitchContourMode;
extern signed char pitchContourA;
extern signed char pitchContourB;
extern signed char pitchContourC;

#endif
