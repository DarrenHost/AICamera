# 模型文件说明 (assets)

本应用全部在端侧离线推理，需要将以下 5 个模型文件放入本目录（`app/src/main/assets/`）。
缺少任一模型时，对应属性会显示为 `N/A`，应用不会崩溃；缺少 `face_landmarker.task` 时无法检测人脸（顶栏会提示「模型缺失」）。

## 必需文件与来源

| 文件名 | 用途 | 输入规格 | 输出 | 来源 |
| --- | --- | --- | --- | --- |
| `face_landmarker.task` | MediaPipe 人脸关键点（外扩为人脸框） | — | 478 点人脸关键点 | [MediaPipe 官方](https://storage.googleapis.com/mediapipe-models/face_landmarker/face_landmarker/float16/1/face_landmarker.task) |
| `gender.tflite` | 性别 | 224×224×3, RGB, 原始像素(0..255) | 单值 sigmoid: >0.5=女 | [EdgeFaceAnalyzer](https://github.com/Reasonant/EdgeFaceAnalyzer) `gender.tflite` |
| `age.tflite` | 年龄段 | 224×224×3, RGB, 原始像素(0..255) | 6 类 softmax | EdgeFaceAnalyzer `age_group.tflite` |
| `emotion_ferplus.tflite` | 表情/情绪 | 224×224×3, RGB, 原始像素(0..255) | 8 类 softmax | EdgeFaceAnalyzer `expression.tflite` |
| `mask_detector.tflite` | 口罩检测 | 224×224×3, 归一化[0,1] | 2 类(WithMask/WithoutMask) | [hiennguyen92](https://github.com/hiennguyen92/face_mask_detection_tflite) `model.tflite` |

> 注：独立的人脸检测模型 `face_detector.task` 已被官方下线，故改用 `face_landmarker.task`（输出关键点，由关键点外扩得到人脸框）。

## 一键下载

在能访问 Google / GitHub（经 jsDelivr 镜像）的网络环境下，于本目录执行：

```powershell
.\download_models.ps1
```

（部分网络环境下 raw.githubusercontent.com 被屏蔽，脚本中的 tflite 通过 jsDelivr CDN 镜像下载；face_landmarker.task 直接从 storage.googleapis.com 下载。）

## 替换模型

若换成其他模型，修改 `vision/AttributeAnalyzer.kt` 中对应的 `ModelSpec` 即可：`inputW/H`、`channels`、`bgr`、`mean`、`scale`、`raw`、`labels` 与输出 `map`。
检测模型相关逻辑见 `vision/FaceDetectorManager.kt`。
