package cn.cqjszx.wenshu.ui.adapter;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

import cn.cqjszx.wenshu.R;
import cn.cqjszx.wenshu.data.entity.ClassSummary;
import cn.cqjszx.wenshu.databinding.ItemClassBinding;

public final class ClassAdapter extends RecyclerView.Adapter<ClassAdapter.VH> {

    public interface Listener {
        void onOpen(ClassSummary item);

        void onImport(ClassSummary item);

        void onMore(ClassSummary item, View anchor);
    }

    private final Listener listener;
    private final List<ClassSummary> items = new ArrayList<>();

    public ClassAdapter(Listener listener) {
        this.listener = listener;
        setHasStableIds(true);
    }

    public void submit(List<ClassSummary> data) {
        if (sameClasses(items, data)) {
            return;
        }
        items.clear();
        if (data != null) {
            items.addAll(data);
        }
        notifyDataSetChanged();
    }

    private static boolean sameClasses(List<ClassSummary> current, List<ClassSummary> next) {
        int size = next == null ? 0 : next.size();
        if (current.size() != size) {
            return false;
        }
        for (int i = 0; i < size; i++) {
            ClassSummary a = current.get(i);
            ClassSummary b = next.get(i);
            if (a.id != b.id
                    || a.studentCount != b.studentCount
                    || a.homeworkCount != b.homeworkCount
                    || !java.util.Objects.equals(a.name, b.name)
                    || !java.util.Objects.equals(a.grade, b.grade)) {
                return false;
            }
        }
        return true;
    }

    @Override
    public long getItemId(int position) {
        return items.get(position).id;
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        ItemClassBinding binding = ItemClassBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false);
        return new VH(binding);
    }

    @Override
    public void onBindViewHolder(@NonNull VH holder, int position) {
        ClassSummary item = items.get(position);
        holder.binding.className.setText(item.name);
        holder.binding.classSummary.setText(holder.itemView.getContext().getString(
                R.string.main_class_summary, item.studentCount, item.homeworkCount));
        String name = item.name == null ? "" : item.name.trim();
        holder.binding.classAvatar.setText(name.isEmpty() ? "班" : name.substring(0, 1));
        holder.binding.getRoot().setOnClickListener(v -> listener.onOpen(item));
        holder.binding.classImport.setOnClickListener(v -> listener.onImport(item));
        holder.binding.classMore.setOnClickListener(v -> listener.onMore(item, v));
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static final class VH extends RecyclerView.ViewHolder {
        final ItemClassBinding binding;

        VH(ItemClassBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }
}
