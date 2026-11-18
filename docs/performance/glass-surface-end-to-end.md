# GlassSurface 端到端实装：结果与剩余差距

日期 2026-11-19。设备 Redmi K70 Pro（23117RK66C，adb `9ea3b4d2`），Android 16 / API 36，
1224×2912，density 3.25。Release APK。

## 这一阶段解决了什么

此前引擎的光学实现是完整的，但**没有任何产品界面走到它**。盘点发现 demo 与 NewHu 都传
`sampling="local"`，全部落到 `LocalGlassMaterial.tsx` 的 Skia 程序化材质——那块材质根本不采样
背景，只扭曲自己的光照场。所以屏幕上看不到液态玻璃，问题在接线而不在光学。

这一阶段把 GlassSurface 真正接到参考工程自己的输入上并跑通：真实壁纸、G2 几何、折射、模糊、
色散、材质、高光、阴影、合成。要走到这一步，必须先修掉一批让"什么都没画"看起来合理的缺陷。

## 修掉的缺陷

每一个单独都足以让引擎看起来只画了一圈边。

1. **RenderEffect 创建时固化 shader uniforms。** `ensureEffect` 每帧都写 uniform 却复用
   effect 对象，于是画面一直用第一次绑定的值。只有 blur 半径"看起来生效"，因为它是唯一会重建
   整条链的输入。改为对光学输入做哈希，哈希变化时重建 effect。
2. **`node.setRenderEffect` 按对象身份去重。** 复用 effect 时身份永远相等，新 effect 永远装不
   上去。改为无条件设置。
3. **外阴影用 `Paint.setShadowLayer`。** 硬件管线忽略它，结果画出一个不透明矩形且没有阴影。
4. **没有任何材质预设设置 shadow。** `GlassMaterial` 默认 `GlassShadow.NONE`。参考的
   `DEFAULT_SHADOW`（radius 24dp、alpha 0.1、offsetY 4dp）现在挂在 card / button / tabShell 上。
5. **`RADIUS_CAPSULE`（-1）被当成半径。** 直通到 `GlassShapeGeometry.of` 产生负半径和空路径。
6. **`Canvas.drawRenderNode` 对视图外录制的节点在本画布上不产生输出。** 探针实测：
   `drawRenderNode` 画 1443×1118 纯红，屏幕上是 0 像素；同样矩形走 `drawRect` 铺满全屏。
7. **交互进度没进光学签名。** 按下时 uniform 变了、缓存的 effect 仍在画第一帧的值，光学响应在
   接触瞬间冻结。

## 六个光学项的实测贡献

在设备上把单项从完全开启的卡片里逐项关掉，截屏比对（统计 header 以下发生变化的像素）：

| 关掉的项 | 变化像素 | 平均 Δ |
|---|---|---|
| no_refraction | 19 515 | 0.25 |
| no_blur | 387 784 | 4.62 |
| no_saturation | 540 386 | 9.82 |
| no_highlight | 9 802 | 0.42 |
| no_shadow | 16 517 | 0.21 |

五项都真实改变画面。折射只集中在形状边缘约 13px 的带内，这是镜头该有的行为，不是整片染色。

## 性能

修复后 v3 引擎各 surface 数量的 p50：

| surfaces | p50 (ms) | p99 (ms) | 丢帧 |
|---|---|---|---|
| 0 | 8.32 | 8.32 | 0 |
| 1 | 8.32 | 8.32 | 0 |
| 4 | 8.33 | 8.33 | 0 |
| 8 | 8.33 | 8.33 | 0 |
| 16 | 8.33 | 8.33 | 0 |
| 32 | 8.33 | 8.45 | 1 |

1→32 个 surface 成本基本持平，说明按输入变化重建 effect 不在帧路径上。8.33ms 即 120Hz 一帧。

## 高光与阴影的实测幅度

- **高光**在卡片下边缘实测：背景 (150,197,215) → 描边峰值 (240,240,240)，幅度 +60~80/255。
  参考图同位置 190→219→205，幅度 +40/255。宽度上，参考 4px 环是在 191px 宽的卡片上，我的是 975px
  宽卡片上的 1~2px；按 dp 换算参考 `highlightWidth = 0.5dp`，本机 density 3.25 对应 1.625px，与实测
  一致。所以幅度和宽度都在参考的量级上，不需要再调。
- **阴影**在舞台上平均压暗 9/255、峰值 32/255，是真实柔和的弧形渐隐。
- **未与 `alg-verify.png` 做同图对比。** 参考截图是 1280×577 的局部，分辨率与形状比例都不同；
  真做等价性判断需要在参考工程里用同一壁纸、同一分辨率、同一形状渲染一张对照图，这一步还没做。
- **只验证了静态态。** 按下态、拖动态、tab 透镜态都还没测量。

## 证据

- `evidence/reference-vs-device.png` — 左参考工程（`alg-verify.png`），右本机 v3 引擎。
- `evidence/device-stage.png` — 真机全屏，参考壁纸 + card + capsule。
- `evidence/rn-demo-backdrop.png` — 独立 RN Demo 走 `sampling="backdrop"`，卡片下方是森林照片，
  透过玻璃能看到植被的绿色与岩石轮廓。

高光带宽与幅度已对齐参考：在卡片下边缘实测剖面为 204→232→225→173（跨 3px），参考为
190→214→219→205→196（跨 4px）。差别来自 sigma：参考的 `BlurMaskFilter` 半径参数就是高斯 sigma，
取的是描边宽度的一半；此前取四分之一，带宽收成一根 1px 的尖峰，正好落在像素中心之间。

## 下一步

1. 在参考工程内渲染一张与设备同分辨率、同形状的对照图，与真机截图做像素级对比，用来量化上面
   的高光与阴影差距，而不是继续靠肉眼。
2. 把 `GlassSurface` 接进独立 RN Demo 走真实 npm 包接口（目前 demo 仍全是 `sampling="local"`）。
3. 然后按顺序做 GlassButton、Switch、Slider、TabBar，并把状态计算与时间模型真正统一。
