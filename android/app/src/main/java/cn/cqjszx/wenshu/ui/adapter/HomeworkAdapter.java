package cn.cqjszx.wenshu.ui.adapter;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import cn.cqjszx.wenshu.R;
import cn.cqjszx.wenshu.data.entity.HomeworkItem;
import cn.cqjszx.wenshu.data.entity.HomeworkSummary;
import cn.cqjszx.wenshu.databinding.ItemHomeworkBinding;
import cn.cqjszx.wenshu.ui.widget.DropdownMenu;
import cn.cqjszx.wenshu.util.DayKey;

/**
 * 作业项卡片：抬头 + 已排的日期列 + 最近一列的完成度。
 *
 * <p>日期列只放胶囊，不画整张表；表格在 {@code HomeworkStatsActivity} 里，
 * 列表页才不会因为列多而横向挤死。
 */
public final class HomeworkAdapter extends RecyclerView.Adapter<HomeworkAdapter.VH> {

    public interface Listener {
        void onOpen(HomeworkItem item);

        void onScan(HomeworkItem item);

        void onMachineScan(HomeworkItem item);

        void onAddDay(HomeworkItem item);

        void onDelete(HomeworkItem item);
    }

    /** 卡片上最多展示的日期胶囊数，多了用「+N」收尾。 */
    private static final int MAX_CHIPS = 6;

    private final Listener listener;
    private final List<HomeworkItem> items = new ArrayList<>();

    public HomeworkAdapter(Listener listener) {
        this.listener = listener;
        setHasStableIds(true);
    }

    public void submit(List<HomeworkItem> data) {
        items.clear();
        if (data != null) {
            items.addAll(data);
        }
        notifyDataSetChanged();
    }

    @Override
    public long getItemId(int position) {
        return items.get(position).title == null ? position
                : items.get(position).title.hashCode();
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ItemHomeworkBinding binding = ItemHomeworkBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false);
        return new VH(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull VH holder, int position) {
        HomeworkItem item = items.get(position);
        Context context = holder.itemView.getContext();
        holder.binding.homeworkTitle.setText(item.title);

        String subject = item.subject == null || item.subject.trim().isEmpty()
                ? "" : item.subject.trim() + "，";
        String days = context.getString(R.string.homework_days_count, item.dayCount());
        String latest = DayKey.label(item.latestCreatedAt);
        String sub = subject + days;
        if (!latest.isEmpty()) {
            sub += "，" + context.getString(R.string.homework_latest_day, latest);
        }
        holder.binding.homeworkSubtitle.setText(sub);

        bindDays(holder.binding.homeworkDays, item);

        int total = Math.max(item.totalStudents, 0);
        int submitted = Math.max(item.latestSubmitted, 0);
        int percent = total == 0 ? 0 : (int) (submitted * 100f / total);
        holder.binding.homeworkProgress.setVisibility(total == 0 ? View.GONE : View.VISIBLE);
        holder.binding.homeworkProgress.setProgressCompat(percent, false);
        boolean done = total > 0 && submitted >= total;
        String status = context.getString(R.string.homework_status, submitted, total);
        if (item.latestLateCount > 0) {
            status += "，" + context.getString(R.string.homework_late_count,
                    item.latestLateCount);
        }
        if (item.latestLeaveCount > 0) {
            status += "，" + context.getString(R.string.homework_leave_count,
                    item.latestLeaveCount);
        }
        holder.binding.homeworkStatus.setText(status);
        holder.binding.homeworkStatus.setTextColor(ContextCompat.getColor(context,
                done ? R.color.success : R.color.on_surface_variant));

        holder.binding.homeworkScan.setText(R.string.homework_scan_short);
        holder.binding.getRoot().setOnClickListener(v -> listener.onOpen(item));
        holder.binding.homeworkScan.setOnClickListener(v -> listener.onScan(item));
        holder.binding.homeworkMore.setOnClickListener(v -> DropdownMenu.show(
                v, null, Collections.singletonList(new DropdownMenu.Item(
                        context.getString(R.string.homework_machine_scan_short))),
                index -> listener.onMachineScan(item)));
        holder.binding.homeworkAddDay.setOnClickListener(v -> listener.onAddDay(item));
        holder.binding.homeworkStats.setOnClickListener(v -> listener.onOpen(item));
        holder.binding.homeworkDelete.setOnClickListener(v -> listener.onDelete(item));
    }

    private void bindDays(LinearLayout container, HomeworkItem item) {
        container.removeAllViews();
        Context context = container.getContext();
        int shown = Math.min(item.days.size(), MAX_CHIPS);
        for (int i = 0; i < shown; i++) {
            HomeworkSummary day = item.days.get(i);
            container.addView(chip(context, DayKey.label(day.createdAt)));
        }
        int rest = item.days.size() - shown;
        if (rest > 0) {
            container.addView(chip(context, "+" + rest));
        }
    }

    private TextView chip(Context context, String text) {
        TextView view = new TextView(context);
        view.setText(text);
        view.setTextSize(11f);
        view.setTextColor(ContextCompat.getColor(context, R.color.on_surface_variant));
        view.setBackgroundResource(R.drawable.bg_day_chip);
        int horizontal = (int) (context.getResources().getDisplayMetrics().density * 9);
        int vertical = (int) (context.getResources().getDisplayMetrics().density * 4);
        view.setPadding(horizontal, vertical, horizontal, vertical);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        params.rightMargin = (int) (context.getResources().getDisplayMetrics().density * 6);
        view.setLayoutParams(params);
        view.setFontFeatureSettings("tnum");
        return view;
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static final class VH extends RecyclerView.ViewHolder {
        final ItemHomeworkBinding binding;

        VH(ItemHomeworkBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }
}
