package cn.cqjszx.wenshu.ui.adapter;

import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

import cn.cqjszx.wenshu.R;
import cn.cqjszx.wenshu.cloud.CloudFile;
import cn.cqjszx.wenshu.databinding.ItemCloudFileBinding;
import cn.cqjszx.wenshu.util.ReportFormatter;

/** 云存储文件列表：名称、大小/来源/时间与下载、删除操作。 */
public final class CloudFileAdapter extends RecyclerView.Adapter<CloudFileAdapter.VH> {

    public interface Listener {
        void onDownload(CloudFile file);

        void onDelete(CloudFile file);
    }

    private final List<CloudFile> items = new ArrayList<>();
    private final Listener listener;

    public CloudFileAdapter(Listener listener) {
        this.listener = listener;
    }

    public void submit(List<CloudFile> data) {
        items.clear();
        if (data != null) {
            items.addAll(data);
        }
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new VH(ItemCloudFileBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull VH holder, int position) {
        CloudFile item = items.get(position);
        holder.binding.cloudName.setText(item.displayName);
        String meta = item.sizeText() + " · " + item.categoryLabel() + " · "
                + item.sourceLabel();
        if (item.createdAt > 0) {
            meta += " · " + ReportFormatter.formatTime(item.createdAt);
        }
        holder.binding.cloudMeta.setText(meta);
        holder.binding.cloudIcon.setImageResource(iconFor(item));
        holder.binding.cloudDownload.setOnClickListener(v -> listener.onDownload(item));
        holder.binding.cloudDelete.setOnClickListener(v -> listener.onDelete(item));
        holder.binding.getRoot().setOnClickListener(v -> listener.onDownload(item));
    }

    private static int iconFor(CloudFile file) {
        switch (file.category) {
            case "image":
                return R.drawable.ic_image;
            case "excel":
            case "pdf":
            case "text":
                return R.drawable.ic_assignment;
            default:
                return R.drawable.ic_cloud;
        }
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static final class VH extends RecyclerView.ViewHolder {
        final ItemCloudFileBinding binding;

        VH(ItemCloudFileBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }
}
