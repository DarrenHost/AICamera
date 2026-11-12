# 下载本应用所需的全部模型文件到当前目录 (app/src/main/assets)。
# 在能访问 Google / GitHub 的网络环境下运行（开发板沙箱可能屏蔽 GitHub，请在可联网的 PC 上执行）。
# 用法: 在 PowerShell 中 cd 到 assets 目录后执行  .\download_models.ps1

$ErrorActionPreference = "Stop"

$models = @(
    # MediaPipe FaceLandmarker 模型（独立 FaceDetector 模型已下线，现用此模型输出关键点并外扩为人脸框）
    @{ name = "face_landmarker.task"; url = "https://storage.googleapis.com/mediapipe-models/face_landmarker/face_landmarker/float16/1/face_landmarker.task" },

    # EdgeFaceAnalyzer: 性别 / 年龄 / 表情（输入均为 224x224 RGB 原始像素）
    @{ name = "gender.tflite";     url = "https://raw.githubusercontent.com/Reasonant/EdgeFaceAnalyzer/main/app/src/main/assets/gender.tflite" },
    @{ name = "age.tflite";        url = "https://raw.githubusercontent.com/Reasonant/EdgeFaceAnalyzer/main/app/src/main/assets/age_group.tflite" },
    @{ name = "emotion_ferplus.tflite"; url = "https://raw.githubusercontent.com/Reasonant/EdgeFaceAnalyzer/main/app/src/main/assets/expression.tflite" },

    # 口罩检测（二分类，输入 224x224）
    @{ name = "mask_detector.tflite"; url = "https://raw.githubusercontent.com/hiennguyen92/face_mask_detection_tflite/master/assets/model.tflite" }
)

foreach ($m in $models) {
    Write-Host "Downloading $($m.name) ..."
    curl.exe -L -o $m.name $m.url
    if (Test-Path $m.name) {
        $size = (Get-Item $m.name).Length
        if ($size -lt 1000) {
            Write-Warning "  $($m.name) 仅 $size 字节，可能下载失败（检查 URL/网络）。"
        } else {
            Write-Host "  OK ($size bytes)"
        }
    }
}

Write-Host "`n完成。请将本目录下这 5 个文件随 APK 打包（已在 build.gradle 中默认打包 assets）。"
