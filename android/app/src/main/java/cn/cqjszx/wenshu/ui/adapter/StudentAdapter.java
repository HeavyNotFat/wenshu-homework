package cn.cqjszx.wenshu.ui.adapter;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import cn.cqjszx.wenshu.R;
import cn.cqjszx.wenshu.data.entity.Student;
import cn.cqjszx.wenshu.databinding.ItemStudentBinding;

public final class StudentAdapter extends RecyclerView.Adapter<StudentAdapter.VH> {

    public interface Listener {
        void onMore(Student item, View anchor);
    }

    /** 手动录入用：点一行就选中，不显示更多按钮。 */
    public interface PickListener {
        void onPick(Student item);
    }

    private final Listener listener;
    private final List<Student> items = new ArrayList<>();
    private final Set<Long> submittedIds = new HashSet<>();
    private PickListener pickListener;
    private boolean moreVisible = true;

    public StudentAdapter(Listener listener) {
        this.listener = listener;
        setHasStableIds(true);
    }

    public void setPickListener(PickListener pickListener) {
        this.pickListener = pickListener;
        this.moreVisible = false;
    }

    public void submit(List<Student> data) {
        if (sameStudents(items, data)) {
            return;
        }
        items.clear();
        if (data != null) {
            items.addAll(data);
        }
        notifyDataSetChanged();
    }

    private static boolean sameStudents(List<Student> current, List<Student> next) {
        int size = next == null ? 0 : next.size();
        if (current.size() != size) {
            return false;
        }
        for (int i = 0; i < size; i++) {
            if (current.get(i) != next.get(i)) {
                return false;
            }
        }
        return true;
    }

    public void setSubmittedIds(Set<Long> ids) {
        if (ids == null ? submittedIds.isEmpty() : submittedIds.equals(ids)) {
            return;
        }
        submittedIds.clear();
        if (ids != null) {
            submittedIds.addAll(ids);
        }
        notifyDataSetChanged();
    }

    public void markSubmitted(long id) {
        if (!submittedIds.add(id)) {
            return;
        }
        for (int i = 0; i < items.size(); i++) {
            if (items.get(i).id == id) {
                notifyItemChanged(i);
                return;
            }
        }
    }

    @Override
    public long getItemId(int position) {
        return items.get(position).id;
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ItemStudentBinding binding = ItemStudentBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false);
        return new VH(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull VH holder, int position) {
        Student item = items.get(position);
        holder.binding.studentName.setText(item.name);
        holder.binding.studentNo.setText(holder.itemView.getContext()
                .getString(R.string.student_no) + " " + item.studentNo);
        String name = item.name == null ? "" : item.name.trim();
        holder.binding.studentAvatar.setText(name.isEmpty() ? "?" : name.substring(0, 1));
        holder.binding.studentStatus.setVisibility(
                submittedIds.contains(item.id) ? View.VISIBLE : View.GONE);
        holder.binding.studentMore.setVisibility(moreVisible ? View.VISIBLE : View.GONE);
        holder.binding.studentMore.setOnClickListener(v -> {
            if (listener != null) {
                listener.onMore(item, v);
            }
        });
        holder.itemView.setOnClickListener(v -> {
            if (pickListener != null) {
                pickListener.onPick(item);
            }
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static final class VH extends RecyclerView.ViewHolder {
        final ItemStudentBinding binding;

        VH(ItemStudentBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }
}
