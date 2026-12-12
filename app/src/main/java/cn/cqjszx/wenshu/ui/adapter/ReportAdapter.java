package cn.cqjszx.wenshu.ui.adapter;

import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

import cn.cqjszx.wenshu.R;
import cn.cqjszx.wenshu.data.entity.Student;
import cn.cqjszx.wenshu.databinding.ItemReportBinding;

/** 未交/已交名单列表。 */
public final class ReportAdapter extends RecyclerView.Adapter<ReportAdapter.VH> {

    private final List<Student> items = new ArrayList<>();
    private boolean submittedMode;

    public void submit(List<Student> data, boolean submittedMode) {
        items.clear();
        if (data != null) {
            items.addAll(data);
        }
        this.submittedMode = submittedMode;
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
        boolean submitted = submittedMode;
        holder.binding.reportStatus.setImageResource(
                submitted ? R.drawable.ic_check_circle : R.drawable.ic_error);
        holder.binding.reportStatus.setColorFilter(holder.itemView.getContext().getColor(
                submitted ? R.color.success : R.color.error));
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
