package com.endpix.nativeapp.ui

/**
 * 原版 TSX 地块属性(RW 代码表「地图代码」sheet)的翻译/说明/值类型/分类.
 * 数据来源: NDT-CT-1.3.2.0 代码表(地图代码 R22-R50 地块类型与地块自定义属性, 参考值单位表).
 */
object TilePropCatalog {
    const val CAT_TERRAIN = 1
    const val CAT_RESOURCE = 2
    const val CAT_UNIT = 3
    const val CAT_CUSTOM = 4
    const val KIND_ALL_PROPS = 0
    const val KIND_TERRAIN = 1
    const val KIND_RESOURCE = 2
    const val KIND_UNIT = 3
    const val KIND_CUSTOM = 4
    const val KIND_ALL_TILES = 6
    const val KIND_NO_PROPS = 7
    // 属性值编辑类型(自定义属性快速挑选时右侧控件用)
    const val VAL_NONE = 0      // 无需填写(地块类型/资源池/随机角度等)
    const val VAL_UNIT = 1      // 单位(从参考值单位表挑选)
    const val VAL_TEAM = 2      // 队伍(none/1..8)
    const val VAL_INT = 3       // 整数
    const val VAL_FLOAT = 4     // 小数
    const val VAL_TEXT = 5      // 文本

    data class Meta(
        val code: String,
        val title: String,
        val description: String,
        val valueType: String,
        val category: Int,
        val order: Int,
    )

    val all: List<Meta> = listOf(
        Meta("land", "陆地", "全单位可通行，可建造", "不需要填写", 1, 0),
        Meta("water", "水", "海军/两栖可通行，可建造", "不需要填写", 1, 1),
        Meta("water-bridge", "水桥", "水面与地面均可通行、建造", "不需要填写", 1, 2),
        Meta("lava", "岩浆", "地面单位不可通行", "不需要填写", 1, 3),
        Meta("lava-cliff", "岩浆-悬崖", "仅空军可通行", "不需要填写", 1, 4),
        Meta("cliff-soft", "悬崖-软", "陆军不可通行，机甲可过", "不需要填写", 1, 5),
        Meta("cliff", "悬崖", "同悬崖-软", "不需要填写", 1, 6),
        Meta("large-cliff", "悬崖-大", "仅可跨越悬崖单位通过", "不需要填写", 1, 7),
        Meta("block-land", "锁定陆军", "陆军不可通行，可降落", "不需要填写", 1, 8),
        Meta("block-buildings", "锁定建筑", "不可建造建筑", "不需要填写", 1, 9),
        Meta("trees", "树", "陆军不可通行，机甲可过", "不需要填写", 1, 10),
        Meta("tree", "树", "同 trees（已废弃）", "不需要填写", 1, 11),
        Meta("large-rock", "大石头", "不可通行，仅飞行器可降落", "不需要填写", 1, 12),
        Meta("stone", "石头", "未知", "不需要填写", 1, 13),
        Meta("small-rock", "小石头", "可建造，陆军会绕行", "不需要填写", 1, 14),
        Meta("res_pool", "资源池", "可放置资源提取器", "不需要填写", 2, 15),
        Meta("unit", "单位", "生成的单位", "unit name", 3, 16),
        Meta("customUnit", "自定义单位", "自定义单位名", "unit name", 3, 17),
        Meta("team", "队伍", "所属玩家", "team id", 3, 18),
        Meta("showFog", "显示迷雾", "揭开区域迷雾", "integer", 3, 19),
        Meta("type", "类型", "树木样式 1.0~2.4", "float", 3, 20),
        Meta("randomRotate", "随机角度", "生成时随机旋转", "不需要填写", 3, 21),
        Meta("randomTileBy", "随机地块", "随机地块数量", "integer", 3, 22),
        Meta("randomTileFixedOffset", "随机地块混合偏移", "随机偏移范围", "integer", 3, 23),
    )

    private val byCode: Map<String, Meta> = all.associateBy { it.code }
    private val byLower: Map<String, Meta> = all.associateBy { it.code.lowercase() }

    /** 参考值表「单位表」: 单位内部代码 -> 中文名(用于 unit/customUnit 属性值显示). */
    private val unitNames: Map<String, String> = mapOf(
        "aaBeamGunship" to "防空AA炮舰",
        "aaBeamGunship_afterburn" to "AA炮舰喷射",
        "airFactory" to "空军工厂",
        "airShip" to "航空母舰",
        "amphibiousJet" to "水陆两用喷气式飞机",
        "antiAirTurret" to "防空炮塔",
        "antiAirTurretFlak" to "防空炮塔高射炮",
        "antiAirTurretT2" to "防空炮塔T2",
        "AntiNukeLaucher" to "反核发射塔",
        "antiNukeLauncherC" to "反核发射器c",
        "artillery" to "火炮",
        "attackSubmarine" to "攻击潜艇",
        "battleShip" to "战舰",
        "bomber" to "轰炸机",
        "bugBee" to "自爆虫",
        "bugExtractor" to "虫族资源提取器",
        "bugExtractorT2" to "虫族资源提取器t2",
        "bugFly" to "飞行建造虫",
        "bugGenerator" to "虫子生成器",
        "bugGeneratorN" to "虫子生成器n",
        "bugGeneratorNT2" to "虫子生成器nt2",
        "bugGeneratorT2" to "虫子生成器t2",
        "bugMelee" to "虫族混战",
        "bugMeleeLarge" to "虫子近战大型",
        "bugMeleeSmall" to "小虫子近战",
        "bugMeleeT31" to "虫子近战t31",
        "bugNest" to "虫巢",
        "bugPickup" to "运输虫",
        "bugRanged" to "远程虫子",
        "bugRangedT2" to "远程虫子t2",
        "bugSpore" to "昆虫孢子",
        "bugTurret" to "窃听器炮塔",
        "bugWasp" to "昆虫黄蜂",
        "builder" to "建造者",
        "builderShip" to "海上建造者",
        "c_amphibiousJet" to "c水陆两用喷气式飞机",
        "c_amphibiousJet_transition" to "c水陆两栖喷气式飞机过渡",
        "c_amphibiousJet_underwater" to "c水下两栖喷气式飞机",
        "c_antiAirTurret" to "c防空炮塔",
        "c_antiAirTurretT2" to "c防空炮塔t2",
        "c_antiAirTurretT3" to "c防空炮塔t3",
        "c_artillery" to "c火炮",
        "c_experimentalTank" to "c实验槽",
        "c_helicopter" to "c直升机",
        "c_interceptor" to "c拦截器",
        "c_laserTank" to "c激光槽",
        "c_mammothTank" to "c巨型坦克",
        "c_tank" to "c坦克",
        "c_turret_t1" to "c炮塔t1",
        "c_turret_t1_artillery" to "c炮塔t1火炮",
        "c_turret_t1_lightning" to "c炮塔t1闪电",
        "c_turret_t2_artillery" to "c炮塔t2火炮",
        "c_turret_t2_flame" to "c炮塔t2火焰",
        "c_turret_t2_gun" to "c炮塔t2炮",
        "c_turret_t2_lightning" to "c炮塔t2雷电",
        "c_turret_t3_gun" to "c炮塔t3炮",
        "combatEngineer" to "战斗工程师",
        "commandCenter" to "指挥中心",
        "creditsCrates" to "资金箱子",
        "crystal_mid" to "中等水晶",
        "crystalResource" to "水晶资源",
        "custom_tank" to "定制储罐",
        "damagingBorder" to "伤害边界",
        "dropship" to "运输船",
        "editorOrBuilder" to "沙盒建造者",
        "example_faction_picker" to "派系选择器示例",
        "experiementalCarrier" to "经验携带者",
        "experimentalDropship" to "实验空投船",
        "experimentalGunship" to "实验炮舰",
        "experimentalGunshipLanded" to "实验炮舰陆地",
        "experimentalHoverTank" to "实验悬浮坦克",
        "experimentalLandFactory" to "实验性陆地工厂",
        "experimentalSpider" to "实验蜘蛛",
        "experimentalTank" to "实验坦克",
        "extractor" to "资源提取器",
        "extractorT1" to "提取器t1",
        "extractorT2" to "提取器t2",
        "extractorT3" to "提取器t3",
        "extractorT3_overclocked" to "提取器t3超频",
        "extractorT3_reinforced" to "提取器t3加固",
        "fabricator" to "工厂",
        "fabricatorT1" to "工厂t1",
        "fabricatorT2" to "工厂t2",
        "fabricatorT3" to "工厂t3",
        "fireBee" to "火蜂",
        "flare_10s" to "火炬10s",
        "fogRevealer" to "揭开迷雾",
        "gunBoat" to "炮艇",
        "gunShip" to "炮舰",
        "heavyArtillery" to "重型火炮",
        "heavyBattleship" to "重型战列舰",
        "heavyHoverTank" to "重型悬浮坦克",
        "heavyInterceptor" to "重型拦截器",
        "heavyMissileShip" to "重型导弹船",
        "heavySub" to "重型潜艇",
        "heavyTank" to "重型坦克",
        "helicopter" to "直升机",
        "hovercraft" to "气垫船",
        "hoverTank" to "悬浮坦克",
        "laboratory" to "实验室",
        "ladybug" to "瓢虫",
        "landFactory" to "陆地工厂",
        "laserDefence" to "激光防御",
        "laserTank" to "激光坦克",
        "lightGunship" to "轻型武装直升机",
        "lightSub" to "轻型潜艇",
        "mammothTank" to "猛犸坦克",
        "mechArtillery" to "机关炮",
        "mechBunker" to "机械煤仓",
        "mechBunkerDeployed" to "机械掩体已部署",
        "mechEngineer" to "机械工程师",
        "mechFactory" to "机械制造厂",
        "mechFactoryT2" to "机械工厂t2",
        "mechFlame" to "机械火焰",
        "mechFlyingLanded" to "机械飞行着陆",
        "mechFlyingTakeoff" to "机械起飞",
        "mechGun" to "基础机甲",
        "mechHeavyMissile" to "机械重型导弹",
        "mechLaser" to "机械激光器",
        "mechLightning" to "机械闪电",
        "mechMinigun" to "机关枪",
        "mechMissile" to "机械导弹",
        "megaTank" to "巨型坦克",
        "missileAirship" to "导弹飞艇",
        "missileShip" to "导弹船",
        "missileTank" to "导弹坦克",
        "missing" to "数据丢失",
        "modularSpider" to "模块化蜘蛛",
        "modularSpider_antiair" to "模块化蜘蛛防空",
        "modularSpider_antiairFlak" to "模块化蜘蛛防空高射炮",
        "modularSpider_antiairT2" to "模块化蜘蛛防空t2",
        "modularSpider_antinuke" to "模块化蜘蛛核弹",
        "modularSpider_artillery" to "模块化蜘蛛式火炮",
        "modularSpider_emptySlot" to "模块化蜘蛛空插槽",
        "modularSpider_fabricator" to "模块化蜘蛛工厂",
        "modularSpider_fabricatorT2" to "模块化蜘蛛工厂t2",
        "modularSpider_gunturret" to "模块化火炮",
        "modularSpider_gunturretT2" to "模块化蜘蛛火炮t2",
        "modularSpider_laserdefense" to "模块化蜘蛛激光防御",
        "modularSpider_lightning" to "模块化蜘蛛闪电",
        "modularSpider_nonEmpty" to "模块化蜘蛛非空",
        "modularSpider_shieldGen" to "模块化护盾发生器",
        "modularSpider_smallgunturret" to "模块化蜘蛛小型炮塔",
        "modularSpider_smallgunturretT2" to "模块化蜘蛛小炮塔t2",
        "nautilusSubmarine" to "鹦鹉螺号",
        "nautilusSubmarineLand" to "鹦鹉螺号【陆地】",
        "nautilusSubmarineSurface" to "鹦鹉螺号【水面】",
        "NukeLaucher" to "核弹发射井",
        "nukeLauncherC" to "核武器发射器c",
        "outpostT1" to "前哨站t1",
        "outpostT2" to "前哨站t2",
        "plasmaTank" to "等离子体罐",
        "repairbay" to "修复湾",
        "robotCrab" to "机器人螃蟹",
        "robotCrabWater" to "机器人螃蟹水",
        "scout" to "侦察",
        "seaFactory" to "海军工厂",
        "spiderBot" to "蜘蛛机器人",
        "spreadingFire" to "火势蔓延",
        "supplyDepot" to "补给站",
        "tank" to "坦克",
        "tankDestroyer" to "坦克杀手",
        "test_tank" to "试验坦克",
        "tree" to "树",
        "turret" to "炮塔",
        "turret_artillery" to "炮塔火炮",
        "turret_flamethrower" to "炮塔火焰喷射器",
        "turretT2" to "转塔T2",
        "turretT3" to "转塔T3",
        "wall_v" to "墙壁v",
        "zoneMarker" to "区域标记",
    )

    fun find(code: String): Meta? {
        val c = code.trim()
        return byCode[c] ?: byLower[c.lowercase()]
    }

    fun categoryOf(code: String): Int = find(code)?.category ?: CAT_CUSTOM

    /** 合并集属性列表面板/标记使用的语义 kind(TilePropListItem.kind). */
    fun kindOf(code: String): Int = when (categoryOf(code)) {
        CAT_TERRAIN -> KIND_TERRAIN
        CAT_RESOURCE -> KIND_RESOURCE
        CAT_UNIT -> KIND_UNIT
        else -> KIND_CUSTOM
    }

    fun titleOf(code: String): String = find(code)?.let { i18n(it.title) } ?: code
    fun descriptionOf(code: String): String = find(code)?.let { i18n(it.description) } ?: i18n("TSX 自定义属性（RW 代码表未收录）", "TSX custom property (not in the RW code table)", "Properti kustom TSX (tidak ada di tabel kode RW)", "Пользовательское свойство TSX (нет в таблице кодов RW)")
    fun valueTypeOf(code: String): String = find(code)?.let { i18n(it.valueType) } ?: "string"
    fun orderOf(code: String): Int = find(code)?.order ?: 1000

    fun unitName(raw: String): String? = unitNames[raw.trim()]

    /** 忽略大小写/首尾空白查单位中文名(INI/TSX 名称大小写常不一致). */
    fun unitNameCI(raw: String): String? {
        val k = raw.trim()
        if (k.isEmpty()) return null
        unitNames[k]?.let { return it }
        val lk = k.lowercase()
        unitNames.entries.firstOrNull { it.key.lowercase() == lk }?.let { return it.value }
        return null
    }

    /** 单位挑选列表: (内部代码, 中文名), 按中文名排序. */
    val unitOptions: List<Pair<String, String>> by lazy {
        unitNames.entries.map { it.key to it.value }.sortedWith(compareBy({ it.second }, { it.first }))
    }

    /** 某属性的值编辑类型: 决定右侧填写控件(无需填写/单位/队伍/整数/小数/文本). */
    fun valueKind(code: String): Int {
        return when (code.trim().lowercase()) {
            "unit", "customunit" -> VAL_UNIT
            "team" -> VAL_TEAM
            "showfog", "randomtileby", "randomtilefixedoffset" -> VAL_INT
            "type" -> VAL_FLOAT
            "land", "water", "water-bridge", "lava", "lava-cliff", "cliff-soft",
            "cliff", "large-cliff", "block-land", "block-buildings", "trees", "tree",
            "large-rock", "stone", "small-rock", "res_pool", "randomrotate" -> VAL_NONE
            else -> if (find(code) != null) VAL_TEXT else VAL_TEXT
        }
    }

    /** 队伍可选项: none(无) 与 1..8. */
    val teamOptions: List<String> = listOf("none", "1", "2", "3", "4", "5", "6", "7", "8")

    /** 新挑选该属性时的默认值. */
    fun defaultValueFor(code: String): String = when (valueKind(code)) {
        VAL_TEAM -> "none"
        else -> ""
    }

    /** 属性值的中文/可读显示(空值返回空串; unit/customUnit 查单位表; team none 显示无). */
    fun valueLabel(code: String, value: String): String {
        val raw = value.trim()
        if (raw.isEmpty()) return ""
        val c = code.trim().lowercase()
        if (c == "unit" || c == "customunit") return unitNames[raw]?.let { i18n(it) } ?: raw
        if (c == "team" && raw.equals("none", ignoreCase = true)) return i18n("无", "None", "Tidak ada", "Нет")
        return raw
    }

    /** 属性标题: 无值显示翻译名(如 岩浆-悬崖), 有值显示 "单位：树" / "队伍：1". */
    fun displayName(code: String, value: String): String {
        val vl = valueLabel(code, value)
        val title = titleOf(code)
        return if (vl.isBlank()) title else "$title：$vl"
    }

    /** 原版 TSX 原始代码行: 如 lava-cliff 或 unit = tree. */
    fun rawLine(code: String, value: String): String {
        val raw = value.trim()
        return if (raw.isBlank()) code else "$code = $raw"
    }

    /** 合并集格内短标签: 有值优先显示翻译值, 空值显示翻译名. */
    fun shortLabel(code: String, value: String): String {
        val vl = valueLabel(code, value)
        return if (vl.isNotBlank()) vl else titleOf(code)
    }
}
