package cn.cqjszx.wenshu.ui;

import cn.cqjszx.wenshu.R;
import cn.cqjszx.wenshu.data.prefs.AppPrefs;

/** 主题选择：只切换背景与玻璃观感，不重建业务页面。 */
public final class ThemeManager {

    public static final String AURORA = "aurora";
    public static final String MINT = "mint";
    public static final String SUNSET = "sunset";
    public static final String SLATE = "slate";

    private ThemeManager() {
    }

    public static int resolve(AppPrefs prefs) {
        if (prefs.isReducedTransparency()) {
            return R.style.Theme_WenShu_Opaque;
        }
        switch (prefs.getTheme()) {
            case MINT:
                return R.style.Theme_WenShu_Mint;
            case SUNSET:
                return R.style.Theme_WenShu_Sunset;
            case SLATE:
                return R.style.Theme_WenShu_Slate;
            default:
                return R.style.Theme_WenShu;
        }
    }
}
