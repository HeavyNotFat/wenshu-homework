package cn.cqjszx.wenshu.ui.adapter;

import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

import cn.cqjszx.wenshu.R;
import cn.cqjszx.wenshu.data.entity.Student;
import cn.cqjszx.wenshu.data.entity.Submission;
import cn.cqjszx.wenshu.databinding.ItemReportBinding;
import cn.cqjszx.wenshu.ui.widget.DropdownMenu;

public final class ReportAdapter extends RecyclerView.Adapter<ReportAdapter.VH> {

    public static final int MODE_UNSUBMITTED = 0;
    public static final int MODE_SUBMITTED = 1;
    public static final int MODE_LEAVE = 2;
    public static final int ACTION_MISSING = -1;

    public interface Listener {
        void onMark(Student item, int status);
    }

    private final Listener listener;
    private final List<Student> items = new ArrayList<>();
    private int mode = MODE_UNSUBMITTED;

    public ReportAdapter(Listener listener) {
        this.listener = listener;
        setHasStableIds(true);
    }

    @Override
    public long getItemId(int position) {
        return items.get(position).id;
    }

    public void submit(List<Student> data, int mode) {
        items.clear();
        if (data != null) {
            items.addAll(data);
        }
        this.mode = mode;
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new VH(ItemReportBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull VH holder, int position) {
        Student item = items.get(position);
        holder.binding.reportIndex.setText(String.valueOf(position + 1));
        holder.binding.reportName.setText(item.name);
        holder.binding.reportNo.setText(holder.itemView.getContext()
                .getString(R.string.student_no) + " " + item.studentNo);
        int colorRes;
        int iconRes;
        if (mode == MODE_SUBMITTED) {
            colorRes = R.color.success;
            iconRes = R.drawable.ic_check_circle;
        } else if (mode == MODE_LEAVE) {
            colorRes = R.color.primary;
            iconRes = R.drawable.ic_error;
        } else {
            colorRes = R.color.error;
            iconRes = R.drawable.ic_error;
        }
        holder.binding.reportStatus.setImageResource(iconRes);
        holder.binding.reportStatus.setColorFilter(holder.itemView.getContext().getColor(colorRes));
        holder.binding.reportStatus.setContentDescription(holder.itemView.getContext()
                .getString(R.string.report_status_action, item.name));
        holder.binding.reportStatus.setOnClickListener(v -> {
            List<DropdownMenu.Item> options = new ArrayList<>();
            options.add(new DropdownMenu.Item(
                    v.getContext().getString(R.string.status_late), R.color.warning));
            options.add(new DropdownMenu.Item(
                    v.getContext().getString(R.string.status_missing), R.color.error,
                    mode == MODE_UNSUBMITTED));
            options.add(new DropdownMenu.Item(
                    v.getContext().getString(R.string.status_leave), R.color.primary,
                    mode == MODE_LEAVE));
            DropdownMenu.show(v, item.name, options, index -> {
                if (listener == null) {
                    return;
                }
                if (index == 0) {
                    listener.onMark(item, Submission.STATUS_LATE);
                } else if (index == 1) {
                    listener.onMark(item, ACTION_MISSING);
                } else if (index == 2) {
                    listener.onMark(item, Submission.STATUS_LEAVE);
                }
            });
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static final class VH extends RecyclerView.ViewHolder {
        final ItemReportBinding binding;

        VH(ItemReportBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }
}
