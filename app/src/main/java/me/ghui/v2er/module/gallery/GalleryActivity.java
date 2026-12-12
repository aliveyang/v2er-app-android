package me.ghui.v2er.module.gallery;

import android.Manifest;
import android.animation.Animator;
import android.animation.AnimatorListenerAdapter;
import android.content.Context;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.media.MediaScannerConnection;
import android.os.Build;
import androidx.viewpager.widget.ViewPager;
import androidx.appcompat.widget.Toolbar;
import androidx.appcompat.content.res.AppCompatResources;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.annotation.Nullable;
import android.view.MenuItem;
import android.view.View;
import android.widget.TextView;

import com.bumptech.glide.request.target.SimpleTarget;
import com.bumptech.glide.request.transition.Transition;

import java.io.File;

import io.reactivex.Observable;
import me.ghui.v2er.util.Check;
import me.ghui.v2er.R;
import me.ghui.v2er.databinding.ActGalleryBinding;
import me.ghui.v2er.general.GlideRequest;
import me.ghui.v2er.image.ImageLoaders;
import me.ghui.v2er.general.Navigator;
import me.ghui.v2er.module.base.BaseActivity;
import me.ghui.v2er.module.base.GalleryViewModel;
import me.ghui.v2er.module.imgviewer.ImagesInfo;
import me.ghui.v2er.network.BaseConsumer;
import me.ghui.v2er.util.FileUtils;
import me.ghui.v2er.util.MediaStoreSaver;
import me.ghui.v2er.util.Utils;
import me.ghui.v2er.util.AppUtils;
import me.ghui.v2er.util.IntentUtils;
import me.ghui.v2er.util.StringUtils;
import me.ghui.v2er.util.Voast;
import me.ghui.v2er.widget.BaseToolBar;

import androidx.lifecycle.ViewModelProvider;

/**
 * Created by ghui on 22/10/2017.
 */

public class GalleryActivity extends BaseActivity implements SwipeToDismissTouchListener.Callback, Toolbar.OnMenuItemClickListener {
    public static final String EXTRA_IMG_DATA = Utils.KEY("extra_img_data");
    private static final int REQUEST_WRITE_STORAGE = 2001;
    ViewPager mViewPager;
    Toolbar mToolBar;
    TextView mIndicatorTv;
    private ActGalleryBinding mBinding;
    private ImagesInfo mData;
    private GalleryViewModel mViewModel;

    public static void open(ImagesInfo imgsData, Context context) {
        // Validate images data before opening gallery
        if (imgsData == null || imgsData.getImages() == null || imgsData.getImages().isEmpty()) {
            Voast.show("图片不存在");
            return;
        }

        // Check if at least one valid image exists
        boolean hasValidImage = false;
        for (ImagesInfo.Images.Image img : imgsData.getImages()) {
            if (img != null && img.getUrl() != null) {
                hasValidImage = true;
                break;
            }
        }

        if (!hasValidImage) {
            Voast.show("图片不存在");
            return;
        }

        Navigator.from(context)
                .putExtra(EXTRA_IMG_DATA, imgsData)
                .to(GalleryActivity.class)
                .start();
    }

    @Override
    protected int pageColor() {
        return Color.BLACK;
    }

    @Override
    protected int attachLayoutRes() {
        return R.layout.act_gallery;
    }

    @Override
    protected void bindViews() {
        mBinding = ActGalleryBinding.bind(mContentRoot);
        mViewPager = mBinding.galleryViewpager;
        mToolBar = mBinding.galleryToolbar;
        mIndicatorTv = mBinding.indicatorTv;
    }

    @Override
    protected boolean supportSlideBack() {
        return false;
    }

    @Override
    protected boolean useMaxContentWidth() {
        return false;
    }

    @Override
    protected BaseToolBar attachToolbar() {
        return null;
    }

    @Override
    protected void init() {
        mViewModel = new ViewModelProvider(this).get(GalleryViewModel.class);
        mToolBar.inflateMenu(R.menu.gallery_toolbar_menu);
        mToolBar.setOverflowIcon(AppCompatResources.getDrawable(this, R.drawable.ic_more_vert_white));
        mToolBar.setOnMenuItemClickListener(this);
        mToolBar.setNavigationOnClickListener(v -> getOnBackPressedDispatcher().onBackPressed());

        mData = (ImagesInfo) getIntent().getSerializableExtra(EXTRA_IMG_DATA);
        GalleryAdapter galleryAdapter = new GalleryAdapter(mData, this);
        galleryAdapter.setSwipeToDissmissListener(this);
        galleryAdapter.setOnImageClickedListener(v -> {
            if (mToolBar.getVisibility() == View.VISIBLE) {
                mToolBar.animate().alpha(0)
                        .setListener(new AnimatorListenerAdapter() {
                            @Override
                            public void onAnimationEnd(Animator animation) {
                                mToolBar.setVisibility(View.GONE);
                                AppUtils.fullScreen(getWindow(), true);
                            }
                        })
                        .start();
            } else {
                mToolBar.setVisibility(View.VISIBLE);
                mToolBar.animate().alpha(1).setListener(null).start();
                AppUtils.fullScreen(getWindow(), false);
            }
        });
        mViewPager.setOffscreenPageLimit(1);
        mViewPager.setAdapter(galleryAdapter);
        int position = mViewModel.getPosition(mData.getPosition());
        mViewPager.setCurrentItem(position);
        mIndicatorTv.setText(getString(R.string.gallery_indicator,
                position + 1, galleryAdapter.getCount()));
        mViewPager.addOnPageChangeListener(new ViewPager.OnPageChangeListener() {
            @Override
            public void onPageScrolled(int position, float positionOffset, int positionOffsetPixels) {
            }

            @Override
            public void onPageSelected(int position) {
                mViewModel.setPosition(position);
                mIndicatorTv.setText(getString(R.string.gallery_indicator,
                        position + 1, galleryAdapter.getCount()));
            }

            @Override
            public void onPageScrollStateChanged(int state) {
            }
        });
    }

    private String getCurrentImage() {
        int index = mViewPager.getCurrentItem();
        if (mData == null || mData.getImages() == null ||
            index < 0 || index >= mData.getImages().size() ||
            mData.getImages().get(index) == null) {
            return null;
        }
        return mData.getImages().get(index).getUrl();
    }

    private void saveImage() {
        String currentImage = getCurrentImage();
        if (currentImage == null) {
            Voast.show("图片不存在");
            return;
        }
        if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P
                && ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this,
                    new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE},
                    REQUEST_WRITE_STORAGE);
            return;
        }
        // Already have permission, do the thing
        glideRequest(currentImage).into(new SimpleTarget<File>() {
            @Override
            public void onResourceReady(File file, Transition<? super File> transition) {
                if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P
                        && !FileUtils.isExternalStorageWritable()) {
                    Voast.show("存储空间不可用");
                    return;
                }
                Observable.just(file)
                        .subscribeOn(io.reactivex.schedulers.Schedulers.io())
                        .map(f -> MediaStoreSaver.save(GalleryActivity.this, f,
                                StringUtils.getTypeFromImgUrl(currentImage)))
                        .observeOn(io.reactivex.android.schedulers.AndroidSchedulers.mainThread())
                        .subscribe(new BaseConsumer<String>() {
                            @Override
                            public void onConsume(String path) {
                                if (Check.notEmpty(path)) {
                                    if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P) {
                                        MediaScannerConnection.scanFile(
                                                GalleryActivity.this, new String[]{path}, null, null);
                                    }
                                    Voast.show("保存成功");
                                } else {
                                    Voast.show("保存失败");
                                }
                            }
                        });
            }

            @Override
            public void onLoadFailed(@Nullable Drawable errorDrawable) {
                Voast.show("图片加载失败");
            }
        });
    }

    @Override
    public boolean onMenuItemClick(MenuItem item) {
        String currentImage = getCurrentImage();
        if (currentImage == null) {
            Voast.show("图片不存在");
            return false;
        }

        switch (item.getItemId()) {
            case R.id.action_open_in_browser:
                IntentUtils.openInBrowser(currentImage, this);
                break;
            case R.id.action_save:
                //check write external permission then do save stuff
                saveImage();
                break;
            case R.id.action_share:
                glideRequest(currentImage).into(new SimpleTarget<File>() {
                    @Override
                    public void onResourceReady(File file, Transition<? super File> transition) {
                        IntentUtils.shareImg(file, StringUtils.getTypeFromImgUrl(currentImage), GalleryActivity.this);
                    }

                    @Override
                    public void onLoadFailed(@Nullable Drawable errorDrawable) {
                        Voast.show("图片加载失败");
                    }
                });
                break;
        }
        return false;
    }

    private GlideRequest<File> glideRequest(String imgUrl) {
        return ImageLoaders.with(this)
                .downloadOnly()
                .load(imgUrl)
                .dontTransform();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQUEST_WRITE_STORAGE) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                saveImage();
            } else {
                Voast.show("需要存储权限才能保存图片");
            }
        }
    }

    @Override
    public void onDismiss() {
        finish();
        overridePendingTransition(0, android.R.anim.fade_out);
    }

    @Override
    public void onMove(float translationY) {
    }


}
