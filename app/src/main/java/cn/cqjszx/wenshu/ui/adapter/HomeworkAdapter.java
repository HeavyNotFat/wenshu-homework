package cn.cqjszx.wenshu.ui.adapter;

import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

import cn.cqjszx.wenshu.R;
import cn.cqjszx.wenshu.data.entity.HomeworkSummary;
import cn.cqjszx.wenshu.databinding.ItemHomeworkBinding;
import cn.cqjszx.wenshu.util.ReportFormatter;

public final class HomeworkAdapter extends RecyclerView.Adapter<HomeworkAdapter.VH> {

    public interface Listener {
        void onScan(HomeworkSummary item);

        void onReport(HomeworkSummary item);

        void onDelete(HomeworkSummary item);
    }

    private final Listener listener;
    private final List<HomeworkSummary> items = new ArrayList<>();

    public HomeworkAdapter(Listener listener) {
        this.listener = listener;
        setHasStableIds(true);
    }

    public void submit(List<HomeworkSummary> data) {
        items.clear();
        if (data != null) {
            items.addAll(data);
        }
        notifyDataSetChanged();
    }

    @Override
    public long getItemId(int position) {
        return items.get(position).id;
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
        HomeworkSummary item = items.get(position);
        holder.binding.homeworkTitle.setText(item.title);
        String subject = item.subject == null || item.subject.trim().isEmpty()
                ? "未填学科" : item.subject.trim();
        String date = ReportFormatter.formatTime(item.createdAt);
        holder.binding.homeworkSubtitle.setText(date.isEmpty() ? subject : subject + " · " + date);
        int total = Math.max(item.totalStudents, 0);
        int submitted = Math.max(item.submittedCount, 0);
        int percent = total == 0 ? 0 : (int) (submitted * 100f / total);
        holder.binding.homeworkProgress.setProgressCompat(percent, false);
        boolean done = total > 0 && submitted >= total;
        holder.binding.homeworkStatus.setText(holder.itemView.getContext().getString(
                R.string.homework_status, submitted, total));
        holder.binding.homeworkStatus.setTextColor(holder.itemView.getContext().getColor(
                done ? R.color.success : R.color.on_surface_variant));
        holder.binding.getRoot().setOnClickListener(v -> listener.onScan(item));
        holder.binding.homeworkScan.setOnClickListener(v -> listener.onScan(item));
        holder.binding.homeworkReport.setOnClickListener(v -> listener.onReport(item));
        holder.binding.homeworkDelete.setOnClickListener(v -> listener.onDelete(item));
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
