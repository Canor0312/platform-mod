package com.shiguang.platform;

public class PlatformData {
    public enum Pattern {
        PLAIN("plain", "一般平台", "全區域統一主平面方塊"),
        CHECKER("checker", "棋盤平台", "2x2 格交錯棋盤樣式"),
        BORDER("border", "邊框平台", "外圍 1 格邊框 + 內部主平面"),
        THICK_BORDER("thick_border", "加粗邊框平台", "外圍 2 格加粗邊框 + 內部主平面");

        public final String id;
        public final String displayName;
        public final String description;

        Pattern(String id, String displayName, String description) {
            this.id = id;
            this.displayName = displayName;
            this.description = description;
        }
    }

    public String patternId = Pattern.PLAIN.id;
    public boolean size3x3 = false;
    public boolean clearAbove = true;
    public boolean fillBelow = true;
    public String mainBlock = "minecraft:stone";
    public String borderBlock = "minecraft:deepslate_bricks";
    public String ownerUuid = "";

    public transient long previewUntilTick = 0;

    public Pattern getPattern() {
        for (Pattern p : Pattern.values()) {
            if (p.id.equals(patternId)) return p;
        }
        return Pattern.BORDER;
    }

    public void setPattern(Pattern p) {
        this.patternId = p.id;
    }
}
