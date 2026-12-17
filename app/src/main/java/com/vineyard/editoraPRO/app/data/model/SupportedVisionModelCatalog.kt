package com.vineyard.editoraPRO.app.data.model

data class ModelDownloadAction(
    val label: String,
    val url: String,
    val isRepoPage: Boolean = false
)

enum class ModelDownloadTier(val badge: String) {
    LITE("LITE"),
    MEDIUM("MEDIUM"),
    HIGH("HIGH"),
    UPGRADED("UPGRADED"),
    SERVER_ONLY("HIGH RAM WARNING")
}

enum class VisionModelCategory(
    val id: String,
    val title: String,
    val subtitle: String
) {
    ONE_STAGE_MATTING(
        id = "part_a_matting",
        title = "Part A • 1-Stage Matting (.onnx) — Best for Slot 1 Photos",
        subtitle = "Hair, fur & soft alpha edges (Lite → Upgraded; also works as Slot 2)"
    ),
    PROMPTABLE_SAM(
        id = "part_b_sam",
        title = "Part B • Promptable SAM / EdgeTAM / SAM 2.1 (.zip) — Best for Slot 2 Video",
        subtitle = "Multi-object tracking, shots & Fix Mask points (Lite → Upgraded; also works in Slot 1)"
    )
}

data class SupportedVisionModelEntry(
    val id: String,
    val category: VisionModelCategory,
    val name: String,
    val tierBadge: String,
    val tier: ModelDownloadTier,
    val sizeAndRes: String,
    val bestFor: String,
    val calibrationNote: String,
    val loginRequired: Boolean = false,
    val loginDetail: String? = null,
    val ramWarning: String? = null,
    val slotRecommendation: String,
    val actions: List<ModelDownloadAction>
)

/**
 * Curated catalog of all officially supported Slot 1 (Photo Detail) & Slot 2 (Video Tracking)
 * ONNX / ZIP vision models ordered strictly from Lite to Upgraded.
 * URLs remain hardcoded internally behind clean action labels and open in an external browser.
 */
object SupportedVisionModelCatalog {

    val slotNotes: List<String> = listOf(
        "Slot 1 (Photo Detail): Runs on Photos (+ Video fallback if Slot 2 is empty).",
        "Slot 2 (Video Tracking): Runs on Video frames when loaded.",
        "Both slots support 1-Stage Matte (.onnx), SAM 1-Embed (.onnx/.zip), HQ-SAM 2-Embed (.zip), and SAM 2 / 2.1 / EdgeTAM 3-Embed (.zip).",
        "Do NOT download .ort files, RVM (r1i..r4i), or SAM 3 (3-file / 4D inputs)."
    )

    val entries: List<SupportedVisionModelEntry> = listOf(
        // =========================================================================
        // PART A: 1-STAGE MATTING MODELS (.onnx — Direct Import in Slot 1 or Slot 2)
        // =========================================================================
        SupportedVisionModelEntry(
            id = "u2netp",
            category = VisionModelCategory.ONE_STAGE_MATTING,
            name = "U2-NetP",
            tierBadge = "LITE",
            tier = ModelDownloadTier.LITE,
            sizeAndRes = "~4.7 MB | 320×320",
            bestFor = "Ultra-lightweight instant cutouts on any phone",
            calibrationNote = "Settings → Calibration: set Norm = ImageNet, Output Head = First Head",
            loginRequired = false,
            slotRecommendation = "Slot 1 / Slot 2",
            actions = listOf(
                ModelDownloadAction(
                    label = "Download u2netp.onnx (~4.7 MB)",
                    url = "https://github.com/danielgatis/rembg/releases/download/v0.0.0/u2netp.onnx"
                )
            )
        ),
        SupportedVisionModelEntry(
            id = "modnet_photo",
            category = VisionModelCategory.ONE_STAGE_MATTING,
            name = "MODNet Photographic Portrait Matting",
            tierBadge = "LITE - PORTRAIT",
            tier = ModelDownloadTier.LITE,
            sizeAndRes = "~25–26 MB | 512×512",
            bestFor = "Fast human portrait photos & human video cutouts (soft hair edges)",
            calibrationNote = "Auto-detected (-1..1 norm) when \"modnet\" is in filename",
            loginRequired = false,
            slotRecommendation = "Slot 1 / Slot 2",
            actions = listOf(
                ModelDownloadAction(
                    label = "Download via GitHub (~25 MB)",
                    url = "https://github.com/Zeyi-Lin/HivisionIDPhotos/releases/download/pretrained-model/modnet_photographic_portrait_matting.onnx"
                ),
                ModelDownloadAction(
                    label = "Download Mirror (HuggingFace)",
                    url = "https://huggingface.co/TheEeeeLin/HivisionIDPhotos_matting/resolve/034769305faf641ad94edfac654aba13be06e816/modnet_photographic_portrait_matting.onnx"
                )
            )
        ),
        SupportedVisionModelEntry(
            id = "hivision_modnet",
            category = VisionModelCategory.ONE_STAGE_MATTING,
            name = "Hivision MODNet",
            tierBadge = "LITE - PORTRAIT",
            tier = ModelDownloadTier.LITE,
            sizeAndRes = "~24.7 MB | 512×512",
            bestFor = "Human portraits on clean / solid backgrounds",
            calibrationNote = "Auto-detected (-1..1 norm) when \"modnet\" is in filename",
            loginRequired = false,
            slotRecommendation = "Slot 1 / Slot 2",
            actions = listOf(
                ModelDownloadAction(
                    label = "Download hivision_modnet.onnx (~24.7 MB)",
                    url = "https://github.com/Zeyi-Lin/HivisionIDPhotos/releases/download/pretrained-model/hivision_modnet.onnx"
                )
            )
        ),
        SupportedVisionModelEntry(
            id = "silueta",
            category = VisionModelCategory.ONE_STAGE_MATTING,
            name = "Silueta",
            tierBadge = "LITE-MEDIUM",
            tier = ModelDownloadTier.LITE,
            sizeAndRes = "~43–44 MB | 320×320",
            bestFor = "Compact general subject matting",
            calibrationNote = "Settings → Calibration: set Norm = ImageNet",
            loginRequired = false,
            slotRecommendation = "Slot 1 / Slot 2",
            actions = listOf(
                ModelDownloadAction(
                    label = "Download silueta.onnx (~43 MB)",
                    url = "https://github.com/danielgatis/rembg/releases/download/v0.0.0/silueta.onnx"
                )
            )
        ),
        SupportedVisionModelEntry(
            id = "bria_rmbg_14_quant",
            category = VisionModelCategory.ONE_STAGE_MATTING,
            name = "BRIA RMBG-1.4 Quantized",
            tierBadge = "MEDIUM",
            tier = ModelDownloadTier.MEDIUM,
            sizeAndRes = "44.4 MB | 1024×1024",
            bestFor = "Sharp 1024×1024 photo cutouts on 8GB phones (safe RAM)",
            calibrationNote = "Rename file with \"rmbg-1.4\" in name (auto-sets -0.5..0.5 norm)",
            loginRequired = true,
            loginDetail = "Requires HuggingFace Login + Accept Bria License on Repo Page first",
            slotRecommendation = "Slot 1 (Recommended 8GB RAM)",
            actions = listOf(
                ModelDownloadAction(
                    label = "1. Open Repo (Login & Agree First)",
                    url = "https://huggingface.co/briaai/RMBG-1.4",
                    isRepoPage = true
                ),
                ModelDownloadAction(
                    label = "2. Download Quantized (44.4 MB)",
                    url = "https://huggingface.co/briaai/RMBG-1.4/resolve/main/onnx/model_quantized.onnx"
                )
            )
        ),
        SupportedVisionModelEntry(
            id = "bria_rmbg_14_fp",
            category = VisionModelCategory.ONE_STAGE_MATTING,
            name = "BRIA RMBG-1.4 FP16 / FP32",
            tierBadge = "MEDIUM-HIGH",
            tier = ModelDownloadTier.MEDIUM,
            sizeAndRes = "88.2 MB FP16 / 176 MB FP32 | 1024×1024",
            bestFor = "Higher-precision 1024×1024 cutouts",
            calibrationNote = "Rename file with \"rmbg-1.4\" in name (auto-sets -0.5..0.5 norm)",
            loginRequired = true,
            loginDetail = "Requires HuggingFace Login + Accept Bria License on Repo Page first",
            slotRecommendation = "Slot 1",
            actions = listOf(
                ModelDownloadAction(
                    label = "1. Open Repo (Login & Agree First)",
                    url = "https://huggingface.co/briaai/RMBG-1.4",
                    isRepoPage = true
                ),
                ModelDownloadAction(
                    label = "2. Download FP16 (88.2 MB)",
                    url = "https://huggingface.co/briaai/RMBG-1.4/resolve/main/onnx/model_fp16.onnx"
                ),
                ModelDownloadAction(
                    label = "3. Download FP32 (176 MB)",
                    url = "https://huggingface.co/briaai/RMBG-1.4/resolve/main/onnx/model.onnx"
                )
            )
        ),
        SupportedVisionModelEntry(
            id = "u2net_family",
            category = VisionModelCategory.ONE_STAGE_MATTING,
            name = "U2-Net General & Human Seg",
            tierBadge = "MEDIUM",
            tier = ModelDownloadTier.MEDIUM,
            sizeAndRes = "~176 MB | 320×320",
            bestFor = "General objects or dedicated human segmentation",
            calibrationNote = "Settings → Calibration: set Norm = ImageNet, Output Head = First Head",
            loginRequired = false,
            slotRecommendation = "Slot 1 / Slot 2",
            actions = listOf(
                ModelDownloadAction(
                    label = "Download General (u2net.onnx)",
                    url = "https://github.com/danielgatis/rembg/releases/download/v0.0.0/u2net.onnx"
                ),
                ModelDownloadAction(
                    label = "Download Human Seg (u2net_human_seg.onnx)",
                    url = "https://github.com/danielgatis/rembg/releases/download/v0.0.0/u2net_human_seg.onnx"
                )
            )
        ),
        SupportedVisionModelEntry(
            id = "isnet_family",
            category = VisionModelCategory.ONE_STAGE_MATTING,
            name = "IS-Net General & Anime",
            tierBadge = "MEDIUM-HIGH",
            tier = ModelDownloadTier.MEDIUM,
            sizeAndRes = "~176 MB | 1024×1024",
            bestFor = "1024×1024 general cutouts & crisp anime/illustration characters",
            calibrationNote = "If edges look off, test Norm = -0.5..0.5 & Output Head = First Head",
            loginRequired = false,
            slotRecommendation = "Slot 1",
            actions = listOf(
                ModelDownloadAction(
                    label = "Download General (isnet-general-use.onnx)",
                    url = "https://github.com/danielgatis/rembg/releases/download/v0.0.0/isnet-general-use.onnx"
                ),
                ModelDownloadAction(
                    label = "Download Anime (isnet-anime.onnx)",
                    url = "https://github.com/danielgatis/rembg/releases/download/v0.0.0/isnet-anime.onnx"
                )
            )
        ),
        SupportedVisionModelEntry(
            id = "birefnet_lite_512",
            category = VisionModelCategory.ONE_STAGE_MATTING,
            name = "BiRefNet-Lite 512",
            tierBadge = "HIGH - PHOTO",
            tier = ModelDownloadTier.HIGH,
            sizeAndRes = "183 MB | 512×512",
            bestFor = "High-detail hair & fine object cutouts at 512×512",
            calibrationNote = "Auto-detected (ImageNet norm)",
            loginRequired = false,
            slotRecommendation = "Slot 1",
            actions = listOf(
                ModelDownloadAction(
                    label = "Open Repo (Download model.onnx)",
                    url = "https://huggingface.co/studioludens/birefnet-lite-512",
                    isRepoPage = true
                )
            )
        ),
        SupportedVisionModelEntry(
            id = "birefnet_lite_1024",
            category = VisionModelCategory.ONE_STAGE_MATTING,
            name = "BiRefNet-Lite 1024",
            tierBadge = "UPGRADED - PHOTO",
            tier = ModelDownloadTier.UPGRADED,
            sizeAndRes = "114.5 MB FP16 / 224 MB FP32 | 1024×1024",
            bestFor = "Upgraded 1024×1024 hair & object cutouts on phones (Slot 1)",
            calibrationNote = "Download onnx/model_fp16.onnx (114.5 MB) for lighter RAM; rename to birefnet_lite_1024_fp16.onnx",
            loginRequired = false,
            slotRecommendation = "Slot 1 (Best Upgraded Photo)",
            actions = listOf(
                ModelDownloadAction(
                    label = "Open Repo (FP16 114.5MB & FP32)",
                    url = "https://huggingface.co/onnx-community/BiRefNet_lite-ONNX",
                    isRepoPage = true
                ),
                ModelDownloadAction(
                    label = "Download Direct FP32 (224 MB)",
                    url = "https://huggingface.co/onnx-community/BiRefNet_lite-ONNX/resolve/main/onnx/model.onnx"
                ),
                ModelDownloadAction(
                    label = "Download Rembg General-Lite (GitHub)",
                    url = "https://github.com/danielgatis/rembg/releases/download/v0.0.0/BiRefNet-general-bb_swin_v1_tiny-epoch_232.onnx"
                )
            )
        ),
        SupportedVisionModelEntry(
            id = "bria_rmbg_20",
            category = VisionModelCategory.ONE_STAGE_MATTING,
            name = "BRIA RMBG-2.0",
            tierBadge = "UPGRADED - HIGHEST QUALITY",
            tier = ModelDownloadTier.UPGRADED,
            sizeAndRes = "234MB Q4 / 366MB Quant / 514MB FP16 / 1.02GB FP32 | 1024×1024",
            bestFor = "Highest quality studio matting for Slot 1 still photos",
            calibrationNote = "Select quantized/q4f16 ONNX inside HuggingFace onnx/ folder for phones",
            loginRequired = true,
            loginDetail = "Requires HuggingFace Login (Gated License); open on GitHub 1.02GB mirror",
            ramWarning = "Very heavy CPU time (~20–37s/image) & high RAM; Slot 1 Photos only (1.02GB requires 12GB+ RAM)",
            slotRecommendation = "Slot 1 Photos Only",
            actions = listOf(
                ModelDownloadAction(
                    label = "Open HF ONNX Folder (Q4 / Quant / FP16)",
                    url = "https://huggingface.co/briaai/RMBG-2.0/tree/main/onnx",
                    isRepoPage = true
                ),
                ModelDownloadAction(
                    label = "Download HF FP32 (1.02 GB, Login)",
                    url = "https://huggingface.co/briaai/RMBG-2.0/resolve/main/onnx/model.onnx"
                ),
                ModelDownloadAction(
                    label = "Download Open GitHub FP32 (1.02 GB)",
                    url = "https://github.com/danielgatis/rembg/releases/download/v0.0.0/bria-rmbg-2.0.onnx"
                )
            )
        ),
        SupportedVisionModelEntry(
            id = "birefnet_heavy_server",
            category = VisionModelCategory.ONE_STAGE_MATTING,
            name = "Full BiRefNet / Swin-Large (Server Only)",
            tierBadge = "HIGH RAM / NOT FOR 8GB PHONES",
            tier = ModelDownloadTier.SERVER_ONLY,
            sizeAndRes = "354 MB – 973 MB | 1024×1024",
            bestFor = "12GB–16GB+ high-RAM devices or desktop reference testing",
            calibrationNote = "Auto-detected ImageNet norm",
            loginRequired = false,
            ramWarning = "Swin-Large 1024×1024 takes 3–6.3+ GB RAM and WILL CRASH standard 8GB Android phones!",
            slotRecommendation = "12GB+ RAM Only",
            actions = listOf(
                ModelDownloadAction(
                    label = "Download Full BiRefNet FP16 (467 MB)",
                    url = "https://huggingface.co/onnx-community/BiRefNet-ONNX/resolve/main/onnx/model_fp16.onnx"
                ),
                ModelDownloadAction(
                    label = "Open BiRefNet-V2-DIS5K (6.3GB RAM)",
                    url = "https://huggingface.co/ZhengPeng7/BiRefNet-V2-DIS5K",
                    isRepoPage = true
                ),
                ModelDownloadAction(
                    label = "Download BiRefNet-Portrait (~973 MB)",
                    url = "https://github.com/danielgatis/rembg/releases/download/v0.0.0/BiRefNet-portrait-epoch_150.onnx"
                ),
                ModelDownloadAction(
                    label = "Download BiRefNet-General (~973 MB)",
                    url = "https://github.com/danielgatis/rembg/releases/download/v0.0.0/BiRefNet-general-epoch_244.onnx"
                )
            )
        ),

        // =========================================================================
        // PART B: PROMPTABLE SAM / EdgeTAM / SAM 2.1 MODELS (.zip — Slot 1 & Slot 2)
        // =========================================================================
        SupportedVisionModelEntry(
            id = "mobile_sam",
            category = VisionModelCategory.PROMPTABLE_SAM,
            name = "MobileSAM (SAM 1-Embed)",
            tierBadge = "LITE",
            tier = ModelDownloadTier.LITE,
            sizeAndRes = "~9 MB Quant / ~44.7 MB FP32 | 1024×1024",
            bestFor = "Ultra-fast interactive promptable segmentation & Fix Mask",
            calibrationNote = "Ready ZIP imports directly; for FP32 pair, download both ONNX files & zip together",
            loginRequired = false,
            slotRecommendation = "Slot 1 / Slot 2",
            actions = listOf(
                ModelDownloadAction(
                    label = "Download Direct Ready ZIP (~9 MB)",
                    url = "https://huggingface.co/vietanhdev/segment-anything-onnx-models/resolve/main/mobile_sam_20230629.zip"
                ),
                ModelDownloadAction(
                    label = "Download FP32 Encoder (28.2 MB)",
                    url = "https://huggingface.co/comicbox/mobilesam-onnx/resolve/main/mobile_sam_image_encoder.onnx"
                ),
                ModelDownloadAction(
                    label = "Download FP32 Decoder (16.5 MB)",
                    url = "https://huggingface.co/Acly/MobileSAM/resolve/main/sam_mask_decoder_multi.onnx"
                )
            )
        ),
        SupportedVisionModelEntry(
            id = "edgetam_onnx",
            category = VisionModelCategory.PROMPTABLE_SAM,
            name = "EdgeTAM-ONNX (SAM 2 3-Embed)",
            tierBadge = "LITE-FAST SAM 2",
            tier = ModelDownloadTier.LITE,
            sizeAndRes = "36.3 MB Total | 1024×1024",
            bestFor = "Fast mobile SAM 2 video cutouts & subject tracking (Slot 2)",
            calibrationNote = "Download both edgetam_encoder.onnx (19.8 MB) + edgetam_decoder.onnx (16.5 MB) and put into 1 .zip",
            loginRequired = false,
            slotRecommendation = "Slot 2 (Best Fast Mobile Video)",
            actions = listOf(
                ModelDownloadAction(
                    label = "Open EdgeTAM-ONNX Repo (Download Pair)",
                    url = "https://huggingface.co/bukuroo/EdgeTAM-ONNX",
                    isRepoPage = true
                )
            )
        ),
        SupportedVisionModelEntry(
            id = "efficientsam_ti",
            category = VisionModelCategory.PROMPTABLE_SAM,
            name = "EfficientSAM-Ti (SAM 1-Embed)",
            tierBadge = "LITE",
            tier = ModelDownloadTier.LITE,
            sizeAndRes = "~40 MB Total | 1024×1024",
            bestFor = "Lightweight mobile promptable cutouts",
            calibrationNote = "Download both Encoder + Decoder ONNX files and put into 1 .zip",
            loginRequired = false,
            slotRecommendation = "Slot 1 / Slot 2",
            actions = listOf(
                ModelDownloadAction(
                    label = "Download Encoder (24.8 MB)",
                    url = "https://huggingface.co/yunyangx/EfficientSAM/resolve/main/efficientsam_ti_encoder.onnx"
                ),
                ModelDownloadAction(
                    label = "Download Decoder (~15 MB)",
                    url = "https://huggingface.co/yunyangx/EfficientSAM/resolve/main/efficientsam_ti_decoder.onnx"
                )
            )
        ),
        SupportedVisionModelEntry(
            id = "sam_1_vit_b",
            category = VisionModelCategory.PROMPTABLE_SAM,
            name = "SAM 1.0 ViT-B (SAM 1-Embed)",
            tierBadge = "MEDIUM",
            tier = ModelDownloadTier.MEDIUM,
            sizeAndRes = "1024×1024",
            bestFor = "Accurate multi-object promptable segmentation",
            calibrationNote = "Direct Ready ZIP imports right away; for Quantized pair, download both & zip together",
            loginRequired = false,
            slotRecommendation = "Slot 1 / Slot 2",
            actions = listOf(
                ModelDownloadAction(
                    label = "Download Direct Ready ZIP",
                    url = "https://huggingface.co/vietanhdev/segment-anything-onnx-models/resolve/main/sam_vit_b_01ec64.zip"
                ),
                ModelDownloadAction(
                    label = "Download Quant Encoder (GitHub)",
                    url = "https://github.com/danielgatis/rembg/releases/download/v0.0.0/vit_b-encoder-quant.onnx"
                ),
                ModelDownloadAction(
                    label = "Download Quant Decoder (GitHub)",
                    url = "https://github.com/danielgatis/rembg/releases/download/v0.0.0/vit_b-decoder-quant.onnx"
                )
            )
        ),
        SupportedVisionModelEntry(
            id = "sam_2_0_family",
            category = VisionModelCategory.PROMPTABLE_SAM,
            name = "SAM 2.0 Family (3-Embed)",
            tierBadge = "MEDIUM",
            tier = ModelDownloadTier.MEDIUM,
            sizeAndRes = "Tiny 148MB / Small 175MB / Base+ 344MB | 1024×1024",
            bestFor = "Video motion tracking & multi-object Fix Mask refinement",
            calibrationNote = "Download any ready ZIP from the SAM 2.0 repository",
            loginRequired = false,
            slotRecommendation = "Slot 2",
            actions = listOf(
                ModelDownloadAction(
                    label = "Open SAM 2.0 ONNX Repo",
                    url = "https://huggingface.co/vietanhdev/segment-anything-2-onnx-models",
                    isRepoPage = true
                )
            )
        ),
        SupportedVisionModelEntry(
            id = "sam_2_1_family",
            category = VisionModelCategory.PROMPTABLE_SAM,
            name = "SAM 2.1 Family (3-Embed Direct ZIPs)",
            tierBadge = "UPGRADED",
            tier = ModelDownloadTier.UPGRADED,
            sizeAndRes = "111 MB – 768 MB | 1024×1024",
            bestFor = "Top-accuracy temporal video tracking & crisp subject masks (Slot 2)",
            calibrationNote = "Hiera-Small (136 MB) is the best safe step-up over Tiny for Slot 2; FP16 Large requires zipping the 2 FP16 files together",
            loginRequired = false,
            ramWarning = "Hiera-Large FP32 (768 MB) exceeds safe RAM on 8GB phones! Use Tiny (111 MB) or Small (136 MB) on 8GB devices.",
            slotRecommendation = "Slot 2 (Small 136MB Recommended)",
            actions = listOf(
                ModelDownloadAction(
                    label = "Download Tiny Hiera-T ZIP (111 MB)",
                    url = "https://huggingface.co/vietanhdev/segment-anything-2.1-onnx-models/resolve/main/sam2.1_hiera_tiny_20260221.zip"
                ),
                ModelDownloadAction(
                    label = "Download Small Hiera-S ZIP (136 MB — Best Safe)",
                    url = "https://huggingface.co/vietanhdev/segment-anything-2.1-onnx-models/resolve/main/sam2.1_hiera_small_20260221.zip"
                ),
                ModelDownloadAction(
                    label = "Download Base+ Hiera-B+ ZIP (259 MB)",
                    url = "https://huggingface.co/vietanhdev/segment-anything-2.1-onnx-models/resolve/main/sam2.1_hiera_base_plus_20260221.zip"
                ),
                ModelDownloadAction(
                    label = "Download Large FP32 ZIP (768 MB — 12GB+ RAM)",
                    url = "https://huggingface.co/vietanhdev/segment-anything-2.1-onnx-models/resolve/main/sam2.1_hiera_large_20260221.zip"
                ),
                ModelDownloadAction(
                    label = "Open Large FP16 Pair Repo (454 MB)",
                    url = "https://huggingface.co/Geo-IA/evo-sam2.1-onnx/tree/main/sam2.1_hiera_large",
                    isRepoPage = true
                )
            )
        ),
        SupportedVisionModelEntry(
            id = "sam_1_vit_h",
            category = VisionModelCategory.PROMPTABLE_SAM,
            name = "SAM 1.0 ViT-H Quantized / FP32",
            tierBadge = "HIGH",
            tier = ModelDownloadTier.HIGH,
            sizeAndRes = "~158 MB Quant / ~630 MB FP32 | 1024×1024",
            bestFor = "Heavyweight SAM 1.0 mask accuracy",
            calibrationNote = "Download sam_vit_h_4b8939_quant.zip from the repository",
            loginRequired = false,
            ramWarning = "FP32 (~630 MB) is heavy; prefer the Quantized (~158 MB) ZIP on phones",
            slotRecommendation = "Slot 1 / Slot 2",
            actions = listOf(
                ModelDownloadAction(
                    label = "Open Repo (Download sam_vit_h_4b8939_quant.zip)",
                    url = "https://huggingface.co/vietanhdev/segment-anything-onnx-models",
                    isRepoPage = true
                )
            )
        )
    )
}