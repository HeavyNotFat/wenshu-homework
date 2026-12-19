package cn.cqjszx.wenshu.ui.widget;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.PopupWindow;
import android.widget.ScrollView;
import android.widget.TextView;

import androidx.core.content.ContextCompat;

import java.util.ArrayList;
import java.util.List;

import cn.cqjszx.wenshu.R;

public final class DropdownMenu {

    public interface Listener {
        void onSelect(int index);
    }

    public static final class Item {
        public final String label;
        public final int colorRes;
        public final boolean selected;

        public Item(String label) {
            this(label, 0, false);
        }

        public Item(String label, int colorRes) {
            this(label, colorRes, false);
        }

        public Item(String label, int colorRes, boolean selected) {
            this.label = label;
            this.colorRes = colorRes;
            this.selected = selected;
        }
    }

    private DropdownMenu() {
    }

    public static void show(View anchor, List<String> labels, Listener listener) {
        List<Item> items = new ArrayList<>();
        if (labels != null) {
            for (String label : labels) {
                items.add(new Item(label));
            }
        }
        show(anchor, null, items, listener);
    }

    public static void show(View anchor, String title, List<Item> items, Listener listener) {
        if (anchor == null || items == null || items.isEmpty()) {
            return;
        }
        Context context = anchor.getContext();
        float density = context.getResources().getDisplayMetrics().density;
        int pad = Math.round(4 * density);
        int optionHeight = Math.round(40 * density);
        int maxListHeight = Math.round(240 * density);
        Typeface mediumTypeface = Typeface.create("sans-serif-medium", Typeface.NORMAL);

        LinearLayout root = new LinearLayout(context);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundResource(R.drawable.bg_dropdown);
        root.setPadding(0, pad, 0, pad);
        root.setClipToOutline(true);

        if (title != null && !title.trim().isEmpty()) {
            TextView header = new TextView(context);
            header.setText(title);
            header.setTextSize(12f);
            header.setTypeface(mediumTypeface);
            header.setTextColor(ContextCompat.getColor(context, R.color.on_surface_variant));
            header.setPadding(Math.round(14 * density), Math.round(8 * density),
                    Math.round(14 * density), Math.round(2 * density));
            root.addView(header);
        }

        ScrollView scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setFillViewport(false);
        LinearLayout list = new LinearLayout(context);
        list.setOrientation(LinearLayout.VERTICAL);

        final PopupWindow[] holder = new PopupWindow[1];
        for (int i = 0; i < items.size(); i++) {
            final int index = i;
            Item item = items.get(i);
            TextView row = new TextView(context);
            row.setText(item.label);
            row.setTextSize(14f);
            row.setTypeface(mediumTypeface);
            row.setSingleLine(true);
            row.setEllipsize(TextUtils.TruncateAt.END);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(Math.round(14 * density), 0, Math.round(14 * density), 0);
            row.setBackgroundResource(R.drawable.bg_dropdown_item);
            int color = item.colorRes == 0
                    ? ContextCompat.getColor(context, R.color.on_surface)
                    : ContextCompat.getColor(context, item.colorRes);
            row.setTextColor(color);
            if (item.selected) {
                row.setTypeface(mediumTypeface, Typeface.BOLD);
                row.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0,
                        R.drawable.ic_check_circle, 0);
                row.setCompoundDrawablePadding(Math.round(8 * density));
                row.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(
                        ContextCompat.getColor(context, R.color.primary)));
            }
            row.setOnClickListener(v -> {
                if (holder[0] != null) {
                    holder[0].dismiss();
                }
                if (listener != null) {
                    listener.onSelect(index);
                }
            });
            list.addView(row, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, optionHeight));
        }

        int listHeight = Math.min(items.size() * optionHeight, maxListHeight);
        scroll.addView(list, new ScrollView.LayoutParams(
                ScrollView.LayoutParams.MATCH_PARENT, ScrollView.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, listHeight));

        int screenWidth = context.getResources().getDisplayMetrics().widthPixels;
        int margin = Math.round(12 * density);
        int maxWidth = screenWidth - margin * 2;
        Paint measure = new Paint(Paint.ANTI_ALIAS_FLAG);
        float scaledDensity = context.getResources().getDisplayMetrics().scaledDensity;
        float contentWidth = 0f;
        if (title != null && !title.trim().isEmpty()) {
            measure.setTypeface(mediumTypeface);
            measure.setTextSize(12f * scaledDensity);
            contentWidth = Math.max(contentWidth,
                    measure.measureText(title) + 28 * density);
        }
        for (Item item : items) {
            measure.setTypeface(item.selected
                    ? Typeface.create(mediumTypeface, Typeface.BOLD) : mediumTypeface);
            measure.setTextSize(14f * scaledDensity);
            float text = measure.measureText(item.label);
            float icon = item.selected ? 32 * density : 0f;
            contentWidth = Math.max(contentWidth, text + icon + 28 * density);
        }
        int minWidth = Math.round(80 * density);
        int anchorWidth = anchor.getWidth();
        int width = Math.max(minWidth, Math.min(maxWidth, (int) Math.ceil(contentWidth)));
        // 按钮型入口跟随入口宽度，避免菜单和入口左右错位；小图标入口只按内容收窄。
        if (anchorWidth > width && anchorWidth <= maxWidth) {
            width = anchorWidth;
        }
        PopupWindow popup = new PopupWindow(root, width,
                ViewGroup.LayoutParams.WRAP_CONTENT, true);
        holder[0] = popup;
        popup.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
        popup.setOutsideTouchable(true);
        popup.setFocusable(true);
        popup.setElevation(10 * density);
        popup.setAnimationStyle(R.style.Animation_WenShu_Dropdown);

        int[] location = new int[2];
        anchor.getLocationOnScreen(location);
        int left = location[0];
        if (width > anchorWidth) {
            // 小图标入口用右对齐，菜单不会向右超出屏幕。
            left = location[0] + anchorWidth - width;
        }
        if (left + width > screenWidth - margin) {
            left = screenWidth - margin - width;
        }
        if (left < margin) {
            left = margin;
        }
        popup.showAsDropDown(anchor, left - location[0], Math.round(4 * density));
    }
}
