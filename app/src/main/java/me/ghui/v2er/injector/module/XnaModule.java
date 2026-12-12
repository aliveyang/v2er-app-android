package me.ghui.v2er.injector.module;

import android.text.TextUtils;
import android.widget.ImageView;

import java.util.ArrayList;
import java.util.List;

import dagger.Module;
import dagger.Provides;
import me.ghui.v2er.network.APIs;
import me.ghui.v2er.image.ImageLoaders;
import me.ghui.v2er.R;
import me.ghui.v2er.adapter.base.CommonLoadMoreAdapter;
import me.ghui.v2er.adapter.base.ViewHolder;
import me.ghui.v2er.module.home.XnaContract;
import me.ghui.v2er.module.home.XnaFragment;
import me.ghui.v2er.module.home.XnaPresenter;
import me.ghui.v2er.network.bean.XnaInfo;
import me.ghui.v2er.util.Check;
import me.ghui.v2er.util.FontSizeUtil;
import me.ghui.v2er.util.ViewHolderFontHelper;
import me.ghui.v2er.widget.LoadMoreRecyclerView;

@Module
public class XnaModule {

    private final XnaFragment mView;

    public XnaModule(XnaFragment view) {
        mView = view;
    }

    @Provides
    public LoadMoreRecyclerView.Adapter<XnaInfo.Item> provideAdapter() {
        return new CommonLoadMoreAdapter<XnaInfo.Item>(mView.getContext(), R.layout.xna_item) {

            @Override
            protected void convert(ViewHolder holder, XnaInfo.Item item, int position) {
                ImageLoaders.with(mContext)
                        .load(item.getAvatar())
                        .placeholder(R.drawable.avatar_placeholder_drawable)
                        .into((ImageView) holder.getView(R.id.avatar_img));

                ViewHolderFontHelper.setTextWithSize(holder, R.id.title_tv,
                        item.getTitle(), FontSizeUtil.getTitleSize());

                List<String> meta = new ArrayList<>(3);
                if (Check.notEmpty(item.getSource())) meta.add(item.getSource());
                if (Check.notEmpty(item.getAuthor())) meta.add(item.getAuthor());
                if (Check.notEmpty(item.getTime())) meta.add(item.getTime());
                ViewHolderFontHelper.setTextWithSize(holder, R.id.xna_meta_tv,
                        TextUtils.join(" · ", meta), FontSizeUtil.getSubTextSize());
            }
        };
    }

    @Provides
    public XnaContract.IPresenter providePresenter(APIs apis) {
        return new XnaPresenter(mView, apis);
    }
}
