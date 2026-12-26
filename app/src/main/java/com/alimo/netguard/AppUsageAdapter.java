package com.alimo.netguard;

import android.graphics.Color;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class AppUsageAdapter extends RecyclerView.Adapter<AppUsageAdapter.VH> {

    public interface OnAppActionListener {
        void onToggleBlock(Models.AppUsageItem item);
        void onSetQuota(Models.AppUsageItem item);
    }

    private List<Models.AppUsageItem> items = new ArrayList<>();
    private final OnAppActionListener listener;

    public AppUsageAdapter(OnAppActionListener listener) {
        this.listener = listener;
    }

    public void setItems(List<Models.AppUsageItem> newItems) {
        this.items = newItems != null ? newItems : new ArrayList<>();
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_app_usage, parent, false);
        return new VH(v);
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int position) {
        Models.AppUsageItem item = items.get(position);
        h.txtRank.setText("#" + item.rank);
        if (item.rank == 1) h.txtRank.setTextColor(Color.parseColor("#FBBF24"));
        else if (item.rank == 2) h.txtRank.setTextColor(Color.parseColor("#CBD5E1"));
        else if (item.rank == 3) h.txtRank.setTextColor(Color.parseColor("#FB923C"));
        else h.txtRank.setTextColor(Color.parseColor("#64748B"));

        if (item.icon != null) {
            h.imgIcon.setImageDrawable(item.icon);
        } else {
            h.imgIcon.setImageResource(android.R.drawable.sym_def_app_icon);
        }

        h.txtAppName.setText(item.displayName);
        h.txtUsageDetails.setText(String.format(Locale.US, "%s (%.1f%%)  •  ↓%s  ↑%s",
                Models.formatBytes(item.getTotalBytes()),
                item.sharePercent,
                Models.formatBytes(item.bytesDown),
                Models.formatBytes(item.bytesUp)));

        boolean isManual = item.packageName.startsWith("manual:") || item.packageName.startsWith("uid.");
        h.btnBlock.setEnabled(!isManual);
        h.btnQuota.setEnabled(!isManual);
        h.btnBlock.setAlpha(isManual ? 0.4f : 1f);
        h.btnQuota.setAlpha(isManual ? 0.4f : 1f);

        if (item.isBlocked) {
            h.btnBlock.setText("Unblock");
            h.btnBlock.setBackgroundColor(Color.parseColor("#16A34A"));
        } else {
            h.btnBlock.setText("Block");
            h.btnBlock.setBackgroundColor(Color.parseColor("#DC2626"));
        }

        if (item.quotaBytes > 0) {
            h.layoutQuotaBar.setVisibility(View.VISIBLE);
            String per = item.quotaPeriod == Models.QuotaPeriod.DAILY ? "Daily" : "Monthly";
            h.txtQuotaLabel.setText(String.format(Locale.US, "%s / %s (%s)",
                    Models.formatBytes(item.quotaUsedBytes),
                    Models.formatBytes(item.quotaBytes),
                    per));
            h.barAppQuota.setProgress((int) item.getQuotaPercent());
        } else {
            h.layoutQuotaBar.setVisibility(View.GONE);
        }

        h.btnBlock.setOnClickListener(v -> listener.onToggleBlock(item));
        h.btnQuota.setOnClickListener(v -> listener.onSetQuota(item));
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static class VH extends RecyclerView.ViewHolder {
        TextView txtRank, txtAppName, txtUsageDetails, txtQuotaLabel;
        ImageView imgIcon;
        Button btnQuota, btnBlock;
        LinearLayout layoutQuotaBar;
        ProgressBar barAppQuota;

        VH(@NonNull View v) {
            super(v);
            txtRank = v.findViewById(R.id.txtRank);
            imgIcon = v.findViewById(R.id.imgIcon);
            txtAppName = v.findViewById(R.id.txtAppName);
            txtUsageDetails = v.findViewById(R.id.txtUsageDetails);
            btnQuota = v.findViewById(R.id.btnQuota);
            btnBlock = v.findViewById(R.id.btnBlock);
            layoutQuotaBar = v.findViewById(R.id.layoutQuotaBar);
            txtQuotaLabel = v.findViewById(R.id.txtQuotaLabel);
            barAppQuota = v.findViewById(R.id.barAppQuota);
        }
    }
}
