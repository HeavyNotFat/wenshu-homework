package cn.cqjszx.wenshu.ui.adapter;

import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

import cn.cqjszx.wenshu.databinding.ItemRecentScanBinding;
import cn.cqjszx.wenshu.util.ReportFormatter;

/** 扫码页底部「最近识别」横向列表。 */
public final class RecentScanAdapter extends RecyclerView.Adapter<RecentScanAdapter.VH> {

    public static final class Entry {
        public final String name;
        public final long scannedAt;

        public Entry(String name, long scannedAt) {
            this.name = name;
            this.scannedAt = scannedAt;
        }
    }

    private static final int MAX_ITEMS = 20;
    private final List<Entry> items = new ArrayList<>();

    /** 新记录插入到最前面，最多保留 20 条，避免长按扫描时无限增长。 */
    public void push(Entry entry) {
        items.add(0, entry);
        while (items.size() > MAX_ITEMS) {
            items.remove(items.size() - 1);
        }
        notifyDataSetChanged();
    }

    public void clear() {
        items.clear();
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new VH(ItemRecentScanBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull VH holder, int position) {
        Entry entry = items.get(position);
        holder.binding.recentName.setText(entry.name);
        holder.binding.recentTime.setText(ReportFormatter.formatTime(entry.scannedAt));
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static final class VH extends RecyclerView.ViewHolder {
        final ItemRecentScanBinding binding;

        VH(ItemRecentScanBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }
}
