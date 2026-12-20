package cn.cqjszx.wenshu.ui;

import androidx.appcompat.app.AppCompatDelegate;

import cn.cqjszx.wenshu.R;
import cn.cqjszx.wenshu.data.prefs.AppPrefs;

/** 主题选择与亮暗基调映射。 */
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

    public static int nightMode(String mode) {
        if (AppPrefs.THEME_MODE_LIGHT.equals(mode)) {
            return AppCompatDelegate.MODE_NIGHT_NO;
        }
        if (AppPrefs.THEME_MODE_DARK.equals(mode)) {
            return AppCompatDelegate.MODE_NIGHT_YES;
        }
        return AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM;
    }
}
