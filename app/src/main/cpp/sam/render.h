#ifndef RENDER_H
#define RENDER_H

void Render();
void SetMouthThroat(unsigned char mouth, unsigned char throat);

// endpix: 声调模式. 打开后音素串里元音后的数字 1-4 作为声调标记,
// 引擎按每个元音的帧范围做音高曲线, 元音之间连续过渡.
extern unsigned char stressAsTone;

#endif
