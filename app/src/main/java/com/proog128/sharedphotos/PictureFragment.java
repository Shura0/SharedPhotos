package com.proog128.sharedphotos;

import android.Manifest;
import android.app.UiModeManager;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.os.AsyncTask;
import android.os.Build;
import android.os.Bundle;
import android.preference.PreferenceManager;
import android.widget.ImageButton;
import android.widget.Toast;
import androidx.core.content.ContextCompat;
import androidx.fragment.app.Fragment;
import androidx.loader.app.LoaderManager;
import androidx.loader.content.Loader;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.ProgressBar;
import android.widget.TextView;

import com.proog128.sharedphotos.filesystem.IPath;

import com.github.chrisbanes.photoview.PhotoViewAttacher;

import static android.content.Context.UI_MODE_SERVICE;

public class PictureFragment extends Fragment implements LoaderManager.LoaderCallbacks<ImageLoader.Image> {
    private static final int REQUEST_STORAGE_PERMISSION = 42;

    private IPath path_;
    private ImageView image_;
    private ProgressBar progress_;
    private ImageButton downloadButton_;
    private PhotoViewAttacher attacher_;
    private TextView caption_;
    private TextView date_;
    private TextView fileName_;
    private ImageLoader.Image loaded_;
    private int orientation_ = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED;

    public void setUrl(IPath path) {
        path_ = path;
    }

    private boolean isTV;

    @Override
    public void setUserVisibleHint(boolean isVisibleToUser) {
        super.setUserVisibleHint(isVisibleToUser);

        updateOrientation();
    }

    @Override
    public View onCreateView(LayoutInflater inflater, ViewGroup container,
                             Bundle savedInstanceState) {
        UiModeManager uiModeManager = (UiModeManager) getActivity().getSystemService(UI_MODE_SERVICE);
        isTV = uiModeManager.getCurrentModeType() == Configuration.UI_MODE_TYPE_TELEVISION;

        ViewGroup rootView = (ViewGroup) inflater.inflate(R.layout.fragment_picture, container, false);

        caption_ = (TextView) rootView.findViewById(R.id.caption);
        date_ = (TextView) rootView.findViewById(R.id.date);
        fileName_ = (TextView) rootView.findViewById(R.id.filename);

        image_ = (ImageView) rootView.findViewById(R.id.image);
        // PhotoViewAttacher drives zoom through the image matrix; ImageView's
        // default FIT_CENTER would ignore that matrix.
        image_.setScaleType(ImageView.ScaleType.MATRIX);
        progress_ = (ProgressBar) rootView.findViewById(R.id.progress);
        attacher_ = new PhotoViewAttacher(image_);

        downloadButton_ = (ImageButton) rootView.findViewById(R.id.download);
        downloadButton_.setEnabled(false);
        downloadButton_.setOnClickListener(new View.OnClickListener() {
            @Override
            public void onClick(View v) {
                downloadImage();
            }
        });

        getLoaderManager().initLoader(0, null, this);

        return rootView;
    }

    @Override
    public void onDestroyView() {
        getLoaderManager().destroyLoader(0);

        super.onDestroyView();
    }

    @Override
    public Loader<ImageLoader.Image> onCreateLoader(int id, Bundle args) {
        progress_.setVisibility(View.VISIBLE);
        return new ImageLoaderTask(getActivity(), path_);
    }

    @Override
    public void onLoadFinished(Loader<ImageLoader.Image> loader, ImageLoader.Image img) {
        progress_.setVisibility(View.GONE);

        Bitmap bmp = img.getBitmap();
        if(bmp.getWidth() > bmp.getHeight()) {
            orientation_ = ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE;
        } else {
            orientation_ = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT;
        }

        image_.setImageBitmap(bmp);
        loaded_ = img;
        applyOverlays();
        attacher_.update();
        downloadButton_.setEnabled(true);

        updateOrientation();
    }

    @Override
    public void onLoaderReset(Loader<ImageLoader.Image> loader) {
        progress_.setVisibility(View.GONE);
        image_.setImageBitmap(null);
        loaded_ = null;
        caption_.setText("");
        date_.setText("");
        fileName_.setText("");
        attacher_.update();
        downloadButton_.setEnabled(false);
    }

    private void applyOverlays() {
        Context context = getActivity();
        if(context == null) {
            return;
        }
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context.getApplicationContext());

        boolean hasImage = loaded_ != null;

        setOverlayText(caption_, hasImage && subtitlesEnabled() ? loaded_.getCaption() : "");

        boolean showDate = prefs.getBoolean(SettingsActivity.KEY_PREF_SHOW_DATE, true);
        setOverlayText(date_, hasImage && showDate ? loaded_.getDate() : "");

        boolean showFilename = prefs.getBoolean(SettingsActivity.KEY_PREF_SHOW_FILENAME, true);
        setOverlayText(fileName_, showFilename && path_ != null ? path_.getLastElementName() : "");
    }

    private static void setOverlayText(TextView view, String text) {
        if(text == null || text.isEmpty()) {
            view.setText("");
            view.setVisibility(View.GONE);
        } else {
            view.setText(text);
            view.setVisibility(View.VISIBLE);
        }
    }

    private void downloadImage() {
        if (path_ == null || !path_.isFile()) {
            return;
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q &&
                ContextCompat.checkSelfPermission(getActivity(), Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE},
                    REQUEST_STORAGE_PERMISSION);
            return;
        }

        new DownloadTask(getActivity()).execute(path_);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        if (requestCode == REQUEST_STORAGE_PERMISSION) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                downloadImage();
            } else {
                Toast.makeText(getActivity(), R.string.download_permission_required, Toast.LENGTH_LONG).show();
            }
            return;
        }
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
    }

    private static class DownloadTask extends AsyncTask<IPath, Void, Boolean> {
        private final Context context_;

        DownloadTask(Context context) {
            context_ = context.getApplicationContext();
        }

        @Override
        protected Boolean doInBackground(IPath... paths) {
            try {
                IPath path = paths[0];
                ImageDownloader.download(context_, path.getContentUrl(), path.getLastElementName());
                return true;
            } catch (Exception e) {
                return false;
            }
        }

        @Override
        protected void onPostExecute(Boolean success) {
            Toast.makeText(context_, success ? R.string.download_success : R.string.download_error,
                    Toast.LENGTH_LONG).show();
        }
    }

    private void updateOrientation() {
        if(autoRotateEnabled()) {
            if (getUserVisibleHint() && orientation_ != ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED) {
                getActivity().setRequestedOrientation(orientation_);
            }
        } else {
            if (getUserVisibleHint()) {
                getActivity().setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED);
            }
        }
    }

    private boolean autoRotateEnabled() {
        if(getActivity() != null && getActivity().getApplicationContext() != null) {
            if (isTV) {
                return false;
            } else {
                SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(getActivity().getApplicationContext());
                return prefs.getBoolean(SettingsActivity.KEY_PREF_AUTO_ROTATE, true);
            }
        }
        return true;
    }

    private boolean subtitlesEnabled() {
        if(getActivity() != null && getActivity().getApplicationContext() != null) {
            SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(getActivity().getApplicationContext());
            return prefs.getBoolean(SettingsActivity.KEY_PREF_SUBTITLE, true);
        }
        return true;
    }
}
