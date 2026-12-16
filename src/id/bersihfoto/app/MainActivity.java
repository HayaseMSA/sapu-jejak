package id.bersihfoto.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentValues;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PointF;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.GradientDrawable;
import android.media.ExifInterface;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.provider.MediaStore;
import android.provider.OpenableColumns;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.SeekBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Sapu Jejak: baca EXIF, hapus metadata, tutupi area sensitif.
 * Offline penuh, tanpa internet/iklan/AI. UI programatik, tanpa AndroidX.
 */
public class MainActivity extends Activity {
    private static final int REQ_GALLERY = 11;
    private static final int REQ_STORAGE = 12;
    private static final int MAX_SIDE = 2048;

    private static final int BG = 0xFF0E1319;
    private static final int CARD = 0xFF1A2431;
    private static final int CARD2 = 0xFF232F40;
    private static final int TEXT = 0xFFF2F5F9;
    private static final int MUTED = 0xFF9FB0C3;
    private static final int ACCENT = 0xFF4FC3F7;
    private static final int BLUE = 0xFF2B3BFF;

    private enum Screen { HOME, INFO, EDITOR }
    private enum Tool { BLUR, MOSAIK, SOLID, HAPUS }

    private SharedPreferences prefs;
    private String lang = "id";
    private Screen screen = Screen.HOME;

    private Bitmap work;            // foto terpilih (maks 2048, orientasi diterapkan)
    private Bitmap editorBmp;       // salinan yang dicoret
    private Bitmap editorSource;    // foto asal editorBmp
    private Bitmap blurredBmp;      // salinan terblur untuk alat Blur
    private int blurredStrength = -1;
    private final List<String[]> exifRows = new ArrayList<>();
    private int tagCount = 0;
    private long fileSize = -1;

    private Tool tool = Tool.BLUR;
    private boolean zoomMode = false;
    private boolean pipetMode = false;
    private boolean pipetChosen = false;   // sudah ada warna bidikan menunggu OK/Batal
    private boolean pipetTouching = false;
    private int pipetColor = Color.BLACK;  // warna kandidat bidikan pipet
    private float pipetTargetX = -1, pipetTargetY = -1;  // titik bidik (layar)
    private float pipetFingerX = -1, pipetFingerY = -1;  // posisi jari (layar)
    private View pipetSwatch;
    private TextView pipetLabel;
    private int solidColor = Color.BLACK;
    // nilai slider
    private int vUkuran = 60;       // px layar (diameter kuas)
    private int vKekuatan = 60;     // 0..100
    private int vTepian = 50;       // 0..100
    private int vPiksel = 24;       // px bitmap
    private int vOffset = 70;       // px layar ke atas

    /** Snapshot editor untuk Undo/Redo, beserta identitas keadaannya. */
    private static class Snapshot {
        final byte[] data;
        final long stateId;
        final boolean original;
        Snapshot(byte[] data, long stateId, boolean original) {
            this.data = data;
            this.stateId = stateId;
            this.original = original;
        }
    }
    private final ArrayDeque<Snapshot> undoStack = new ArrayDeque<>();
    private final ArrayDeque<Snapshot> redoStack = new ArrayDeque<>();
    private View undoBtn;
    private View redoBtn;
    private View saveBtn;
    // Identitas keadaan editor untuk tombol Simpan: Simpan hanya aktif
    // bila keadaan sekarang berbeda dari keadaan bersih terakhir
    // (awal, sesudah Reset, atau sesudah berhasil menyimpan).
    private long editorStateId = 0;
    private long cleanStateId = 0;
    private long nextStateId = 0;
    private boolean editorOriginal = true;  // isi editor masih foto asli
    // Cakupan alpha coretan yang sedang berjalan: alpha maksimum yang
    // sudah diterapkan per piksel, agar cap yang tumpang tindih tidak
    // menumpuk alpha dan menyempitkan tepian halus.
    private byte[] strokeCov;
    private int covW = 0, covH = 0;
    private int covMinX, covMinY, covMaxX, covMaxY;  // kotak piksel tersentuh
    private boolean covTouched = false;
    private View cleanCard;
    private boolean savingClean = false;  // cegah spam tombol Bersihkan Metadata
    // buffer cap piksel (dipakai ulang, tidak alokasi per cap)
    private int[] stampDstBuf;
    private int[] stampSrcBuf;
    // cache warna sel mosaik statis: kisi global sejajar bitmap asli
    private Bitmap mosaicWorkRef;
    private int mosaicCell = -1;
    private int mosaicCols = 0, mosaicRows = 0;
    private int[] mosaicColors;
    private boolean[] mosaicDone;
    private int pendingSave = 0;    // 1 = bersih dari info, 2 = hasil editor

    private EditorView editorView;
    private LinearLayout sliderBox;
    private LinearLayout toolRow;
    private TextView tagMarker;

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        prefs = getSharedPreferences("bersihfoto", MODE_PRIVATE);
        lang = prefs.getString("lang", null);
        if (lang == null) {
            String sys = Locale.getDefault().getLanguage();
            lang = "id";
            for (String c : Lang.CODES) if (c.equals(sys)) lang = c;
        }
        showHome();
    }

    private String t(String key) { return Lang.tr(lang, key); }
    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v,
                getResources().getDisplayMetrics());
    }
    private void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    private GradientDrawable rounded(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private TextView text(String s, float sp, int color, boolean bold) {
        TextView tv = new TextView(this);
        tv.setText(s);
        tv.setTextSize(sp);
        tv.setTextColor(color);
        if (bold) tv.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        return tv;
    }

    private void animateIn(View v, int index) {
        v.setAlpha(0f);
        v.setTranslationY(dp(24));
        v.animate().alpha(1f).translationY(0f).setDuration(320)
                .setStartDelay(index * 70L)
                .setInterpolator(new DecelerateInterpolator()).start();
    }


    // Kode aksi tombol (tanpa lambda, mengikuti pola Jiplak AR agar d8 aman)
    private static final int ACT_PICK=1, ACT_HOME=2, ACT_INFO=3, ACT_SAVE_CLEAN=4,
            ACT_EDITOR=5, ACT_BLUR=6, ACT_MOSAIK=7, ACT_SOLID=8, ACT_ZOOM=9,
            ACT_UNDO=10, ACT_RESET=11, ACT_SAVE_EDITOR=12, ACT_COLOR=13, ACT_PIPET=14,
            ACT_PIPET_OK=15, ACT_PIPET_CANCEL=16, ACT_HAPUS=17, ACT_REDO=18;
    private View.OnClickListener onClick(final int action) {
        return new View.OnClickListener() {
            @Override public void onClick(View v) {
                switch (action) {
                    case ACT_PICK: pickPhoto(); break;
                    case ACT_HOME: showHome(); break;
                    case ACT_INFO: showInfo(); break;
                    case ACT_SAVE_CLEAN: saveClean(work, 1); break;
                    case ACT_EDITOR: showEditor(); break;
                    case ACT_BLUR: selectTool(Tool.BLUR); break;
                    case ACT_MOSAIK: selectTool(Tool.MOSAIK); break;
                    case ACT_SOLID: selectTool(Tool.SOLID); break;
                    case ACT_HAPUS: selectTool(Tool.HAPUS); break;
                    case ACT_ZOOM:
                        zoomMode = !zoomMode;
                        if (pipetMode) { pipetMode = false; pipetChosen = false; rebuildSliders(); }
                        if (zoomMode) toast(t("Geser untuk melihat, cubit untuk zoom. Matikan Perbesar untuk mencoret lagi."));
                        rebuildTools(); break;
                    case ACT_UNDO: doUndo(); break;
                    case ACT_REDO: doRedo(); break;
                    case ACT_RESET: doReset(); break;
                    case ACT_SAVE_EDITOR: if (isSaveEnabled()) saveClean(editorBmp, 2); break;
                    case ACT_COLOR: pickColorDialog(); break;
                    case ACT_PIPET:
                        if (pipetMode) {
                            cancelPipet();
                        } else {
                            pipetMode = true;
                            pipetChosen = false;
                            pipetTouching = false;
                            pipetTargetX = pipetTargetY = -1;
                            pipetColor = solidColor;
                            zoomMode = false;
                            toast(t("Geser untuk membidik warna, lalu tekan OK."));
                            rebuildTools();
                            rebuildSliders();
                        }
                        break;
                    case ACT_PIPET_OK:
                        if (pipetChosen) solidColor = pipetColor;
                        pipetMode = false;
                        pipetChosen = false;
                        toast(t("Warna diambil dari foto."));
                        rebuildSliders();
                        if (editorView != null) editorView.invalidate();
                        break;
                    case ACT_PIPET_CANCEL:
                        cancelPipet();
                        break;
                }
            }
        };
    }

    // ================= BERANDA =================
    private void showHome() {
        screen = Screen.HOME;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setPadding(dp(20), dp(28), dp(20), dp(20));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = text("Sapu Jejak", 30, TEXT, true);
        head.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(langButton());
        root.addView(head);

        TextView sub = text(t("Baca EXIF, hapus metadata, tutupi area sensitif."), 15, MUTED, false);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        sp.topMargin = dp(6); sp.bottomMargin = dp(20);
        root.addView(sub, sp);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(rounded(CARD, 24));
        card.setPadding(dp(22), dp(22), dp(22), dp(22));
        ImageView ic = new ImageView(this);
        ic.setImageResource(R.drawable.ic_photo);
        ic.setColorFilter(ACCENT);
        LinearLayout iconBox = new LinearLayout(this);
        iconBox.setGravity(Gravity.CENTER);
        iconBox.setBackground(rounded(CARD2, 18));
        iconBox.addView(ic, new LinearLayout.LayoutParams(dp(40), dp(40)));
        card.addView(iconBox, new LinearLayout.LayoutParams(dp(72), dp(72)));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(18), 0, 0, 0);
        texts.addView(text(t("Pilih Foto"), 21, TEXT, true));
        TextView d = text(t("Pilih foto dari galeri untuk diperiksa."), 14, MUTED, false);
        d.setPadding(0, dp(4), 0, 0);
        texts.addView(d);
        card.addView(texts, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        card.setOnClickListener(onClick(ACT_PICK));
        root.addView(card, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        animateIn(head, 0); animateIn(sub, 1); animateIn(card, 2);
    }

    private View langButton() {
        LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.HORIZONTAL);
        b.setGravity(Gravity.CENTER_VERTICAL);
        b.setBackground(rounded(CARD, 14));
        b.setPadding(dp(8), dp(7), dp(8), dp(7));
        b.setMinimumWidth(dp(64));
        FlagView flag = new FlagView(lang);
        b.addView(flag, new LinearLayout.LayoutParams(dp(30), dp(21)));
        TextView code = text(lang.toUpperCase(Locale.US), 14, TEXT, true);
        code.setPadding(dp(7), 0, 0, 0);
        b.addView(code);
        b.setContentDescription(t("Bahasa"));
        b.setOnClickListener(new View.OnClickListener() {
            @Override public void onClick(View v) {
            new AlertDialog.Builder(MainActivity.this)
                    .setTitle(t("Bahasa"))
                    .setItems(Lang.NAMES, new android.content.DialogInterface.OnClickListener() {
                        @Override public void onClick(android.content.DialogInterface dlg, int which) {
                            lang = Lang.CODES[which];
                            prefs.edit().putString("lang", lang).apply();
                            if (screen == Screen.HOME) showHome();
                            else if (screen == Screen.INFO) showInfo();
                            else showEditor();
                        }
                    }).show();
            }
        });
        return b;
    }

    /** Bendera kecil digambar Canvas. */
    private class FlagView extends View {
        private final String code;
        FlagView(String code) { super(MainActivity.this); this.code = code; }
        @Override protected void onDraw(Canvas c) {
            float w = getWidth(), h = getHeight();
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
            Path clip = new Path();
            clip.addRoundRect(new RectF(0, 0, w, h), h * 0.18f, h * 0.18f, Path.Direction.CW);
            c.clipPath(clip);
            if ("id".equals(code)) {
                p.setColor(0xFFE53935); c.drawRect(0, 0, w, h / 2, p);
                p.setColor(Color.WHITE); c.drawRect(0, h / 2, w, h, p);
            } else if ("en".equals(code)) {
                p.setColor(0xFF1E3A8A); c.drawRect(0, 0, w, h, p);
                p.setColor(Color.WHITE);
                for (int i = 0; i < 3; i++) c.drawRect(0, h * (0.18f + i * 0.28f), w, h * (0.32f + i * 0.28f), p);
                p.setColor(0xFFB71C1C); c.drawRect(0, 0, w * 0.45f, h * 0.55f, p);
            } else if ("ja".equals(code)) {
                p.setColor(Color.WHITE); c.drawRect(0, 0, w, h, p);
                p.setColor(0xFFD32F2F); c.drawCircle(w / 2, h / 2, h * 0.30f, p);
            } else if ("ru".equals(code)) {
                p.setColor(Color.WHITE); c.drawRect(0, 0, w, h / 3, p);
                p.setColor(0xFF1E5AA8); c.drawRect(0, h / 3, w, 2 * h / 3, p);
                p.setColor(0xFFD32F2F); c.drawRect(0, 2 * h / 3, w, h, p);
            } else { // es
                p.setColor(0xFFD32F2F); c.drawRect(0, 0, w, h, p);
                p.setColor(0xFFFFC53D); c.drawRect(0, h * 0.28f, w, h * 0.72f, p);
            }
        }
    }

    // ================= PILIH FOTO =================
    private void pickPhoto() {
        // Android 13+: photo picker sistem; di bawahnya galeri langsung;
        // pemilih berkas hanya cadangan terakhir.
        List<Intent> tries = new ArrayList<>();
        if (Build.VERSION.SDK_INT >= 33) {
            Intent i = new Intent(MediaStore.ACTION_PICK_IMAGES);
            i.setType("image/*");
            tries.add(i);
        }
        Intent pick = new Intent(Intent.ACTION_PICK);
        pick.setDataAndType(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, "image/*");
        tries.add(pick);
        Intent get = new Intent(Intent.ACTION_GET_CONTENT);
        get.setType("image/*");
        get.addCategory(Intent.CATEGORY_OPENABLE);
        tries.add(get);
        for (Intent i : tries) {
            try {
                startActivityForResult(i, REQ_GALLERY);
                return;
            } catch (Exception ignored) { }
        }
        toast(t("Tidak ada aplikasi pemilih foto di ponsel ini."));
    }

    @Override protected void onActivityResult(int req, int res, Intent data) {
        super.onActivityResult(req, res, data);
        if (req == REQ_GALLERY && res == RESULT_OK && data != null && data.getData() != null) {
            loadPhoto(data.getData());
        }
    }

    private void loadPhoto(Uri uri) {
        try {
            fileSize = -1;
            try (Cursor cur = getContentResolver().query(uri,
                    new String[]{OpenableColumns.SIZE}, null, null, null)) {
                if (cur != null && cur.moveToFirst() && !cur.isNull(0)) fileSize = cur.getLong(0);
            } catch (Exception ignored) { }

            ExifInterface exif = null;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in != null) exif = new ExifInterface(in);
            } catch (Exception ignored) { }

            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                BitmapFactory.decodeStream(in, null, bounds);
            }
            if (bounds.outWidth <= 0) throw new Exception(t("format foto tidak dikenali"));
            int sample = 1;
            while (Math.max(bounds.outWidth, bounds.outHeight) / (sample * 2) >= MAX_SIDE) sample *= 2;
            BitmapFactory.Options opt = new BitmapFactory.Options();
            opt.inSampleSize = sample;
            Bitmap bmp;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                bmp = BitmapFactory.decodeStream(in, null, opt);
            }
            if (bmp == null) throw new Exception(t("format foto tidak dikenali"));
            if (Math.max(bmp.getWidth(), bmp.getHeight()) > MAX_SIDE) {
                float s = (float) MAX_SIDE / Math.max(bmp.getWidth(), bmp.getHeight());
                Bitmap scaled = Bitmap.createScaledBitmap(bmp,
                        Math.round(bmp.getWidth() * s), Math.round(bmp.getHeight() * s), true);
                if (scaled != bmp) bmp.recycle();
                bmp = scaled;
            }
            bmp = applyOrientation(bmp, exif);
            if (work != null && work != bmp) work.recycle();
            work = bmp;
            readExif(exif);
            showInfo();
        } catch (Exception e) {
            toast(t("Gagal memuat foto: ") + e.getMessage());
        }
    }

    private Bitmap applyOrientation(Bitmap bmp, ExifInterface exif) {
        if (exif == null) return bmp;
        int o = exif.getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL);
        Matrix m = new Matrix();
        switch (o) {
            case ExifInterface.ORIENTATION_ROTATE_90: m.postRotate(90); break;
            case ExifInterface.ORIENTATION_ROTATE_180: m.postRotate(180); break;
            case ExifInterface.ORIENTATION_ROTATE_270: m.postRotate(270); break;
            case ExifInterface.ORIENTATION_FLIP_HORIZONTAL: m.postScale(-1, 1); break;
            case ExifInterface.ORIENTATION_FLIP_VERTICAL: m.postScale(1, -1); break;
            default: return bmp;
        }
        try {
            Bitmap out = Bitmap.createBitmap(bmp, 0, 0, bmp.getWidth(), bmp.getHeight(), m, true);
            if (out != bmp) bmp.recycle();
            return out;
        } catch (OutOfMemoryError e) {
            return bmp;
        }
    }

    // ================= EXIF =================
    private static final String[] ALL_TAGS = {
            ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_SOFTWARE,
            ExifInterface.TAG_DATETIME, ExifInterface.TAG_DATETIME_ORIGINAL,
            ExifInterface.TAG_DATETIME_DIGITIZED, ExifInterface.TAG_EXPOSURE_TIME,
            ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_ISO_SPEED_RATINGS,
            ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_FLASH,
            ExifInterface.TAG_WHITE_BALANCE, ExifInterface.TAG_METERING_MODE,
            ExifInterface.TAG_EXPOSURE_MODE, ExifInterface.TAG_EXPOSURE_PROGRAM,
            ExifInterface.TAG_EXPOSURE_BIAS_VALUE, ExifInterface.TAG_LIGHT_SOURCE,
            ExifInterface.TAG_SCENE_CAPTURE_TYPE, ExifInterface.TAG_SENSING_METHOD,
            ExifInterface.TAG_FILE_SOURCE, ExifInterface.TAG_CUSTOM_RENDERED,
            ExifInterface.TAG_DIGITAL_ZOOM_RATIO, ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM,
            ExifInterface.TAG_PIXEL_X_DIMENSION, ExifInterface.TAG_PIXEL_Y_DIMENSION,
            ExifInterface.TAG_IMAGE_WIDTH, ExifInterface.TAG_IMAGE_LENGTH,
            ExifInterface.TAG_ORIENTATION, ExifInterface.TAG_X_RESOLUTION,
            ExifInterface.TAG_Y_RESOLUTION, ExifInterface.TAG_RESOLUTION_UNIT,
            ExifInterface.TAG_Y_CB_CR_POSITIONING, ExifInterface.TAG_COMPRESSION,
            ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LATITUDE_REF,
            ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF,
            ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_ALTITUDE_REF,
            ExifInterface.TAG_GPS_TIMESTAMP, ExifInterface.TAG_GPS_DATESTAMP,
            ExifInterface.TAG_GPS_PROCESSING_METHOD, ExifInterface.TAG_GPS_SPEED,
            ExifInterface.TAG_GPS_IMG_DIRECTION, "LensMake",
            "LensModel", "LensSpecification",
            "BodySerialNumber", "CameraOwnerName",
            ExifInterface.TAG_IMAGE_DESCRIPTION, ExifInterface.TAG_ARTIST,
            ExifInterface.TAG_COPYRIGHT, ExifInterface.TAG_USER_COMMENT,
            ExifInterface.TAG_MAKER_NOTE, ExifInterface.TAG_THUMBNAIL_IMAGE_WIDTH,
            ExifInterface.TAG_THUMBNAIL_IMAGE_LENGTH, ExifInterface.TAG_JPEG_INTERCHANGE_FORMAT,
            ExifInterface.TAG_JPEG_INTERCHANGE_FORMAT_LENGTH, ExifInterface.TAG_STRIP_OFFSETS,
            ExifInterface.TAG_ROWS_PER_STRIP, ExifInterface.TAG_STRIP_BYTE_COUNTS,
            ExifInterface.TAG_BITS_PER_SAMPLE, ExifInterface.TAG_SAMPLES_PER_PIXEL,
            ExifInterface.TAG_PLANAR_CONFIGURATION, ExifInterface.TAG_SUBSEC_TIME,
            ExifInterface.TAG_SUBSEC_TIME_ORIGINAL, ExifInterface.TAG_SUBSEC_TIME_DIGITIZED,
            ExifInterface.TAG_BRIGHTNESS_VALUE, ExifInterface.TAG_COLOR_SPACE,
            ExifInterface.TAG_COMPONENTS_CONFIGURATION, ExifInterface.TAG_COMPRESSED_BITS_PER_PIXEL,
            ExifInterface.TAG_CONTRAST, ExifInterface.TAG_DEVICE_SETTING_DESCRIPTION,
            ExifInterface.TAG_EXIF_VERSION, ExifInterface.TAG_FLASHPIX_VERSION,
            ExifInterface.TAG_GAIN_CONTROL, ExifInterface.TAG_MAX_APERTURE_VALUE,
            ExifInterface.TAG_RELATED_SOUND_FILE, ExifInterface.TAG_SATURATION,
            ExifInterface.TAG_SCENE_TYPE, ExifInterface.TAG_SHARPNESS,
            ExifInterface.TAG_SHUTTER_SPEED_VALUE, ExifInterface.TAG_SPATIAL_FREQUENCY_RESPONSE,
            ExifInterface.TAG_SUBJECT_AREA, ExifInterface.TAG_SUBJECT_DISTANCE,
            ExifInterface.TAG_SUBJECT_DISTANCE_RANGE, ExifInterface.TAG_SUBJECT_LOCATION,
            ExifInterface.TAG_OECF, ExifInterface.TAG_APERTURE_VALUE,
    };

    static int countTags(ExifInterface exif) {
        if (exif == null) return 0;
        int n = 0;
        for (String tag : ALL_TAGS) {
            try {
                if (exif.getAttribute(tag) != null) n++;
            } catch (Exception ignored) { }
        }
        return n;
    }

    private String attr(ExifInterface exif, String tag) {
        if (exif == null) return null;
        try {
            String v = exif.getAttribute(tag);
            return (v == null || v.trim().isEmpty()) ? null : v.trim();
        } catch (Exception e) { return null; }
    }

    private void readExif(ExifInterface exif) {
        exifRows.clear();
        tagCount = countTags(exif);
        String make = attr(exif, ExifInterface.TAG_MAKE);
        String model = attr(exif, ExifInterface.TAG_MODEL);
        String device = make == null ? model
                : (model == null ? make
                : (model.toLowerCase(Locale.US).startsWith(make.toLowerCase(Locale.US))
                        ? model : make + " " + model));
        addRow("Merek / tipe HP", device);

        String lens = attr(exif, "LensModel");
        if (lens == null) lens = attr(exif, "LensMake");
        String focal = null;
        if (exif != null) {
            double f = exif.getAttributeDouble(ExifInterface.TAG_FOCAL_LENGTH, 0);
            if (f > 0) focal = String.format(Locale.US, "%.1f mm", f);
        }
        addRow("Lensa", lens == null ? focal
                : (focal == null ? lens : lens + " · " + focal));

        String when = attr(exif, ExifInterface.TAG_DATETIME_ORIGINAL);
        if (when == null) when = attr(exif, ExifInterface.TAG_DATETIME);
        addRow("Waktu diambil", when == null ? null : when.replaceFirst(
                "^(\\d{4}):(\\d{2}):(\\d{2})", "$1-$2-$3"));

        String gps = null;
        if (exif != null) {
            float[] ll = new float[2];
            if (exif.getLatLong(ll)) {
                gps = String.format(Locale.US, "%.6f, %.6f", ll[0], ll[1]);
            }
        }
        addRow("Lokasi GPS", gps);

        if (work != null) {
            exifRows.add(new String[]{"Resolusi", work.getWidth() + " × " + work.getHeight()});
        }
        if (fileSize > 0) {
            exifRows.add(new String[]{"Ukuran berkas", fileSize >= 1024 * 1024
                    ? String.format(Locale.US, "%.1f MB", fileSize / 1048576.0)
                    : Math.max(1, fileSize / 1024) + " KB"});
        }
        exifRows.add(new String[]{"Tag metadata", String.valueOf(tagCount)});
    }

    private void addRow(String label, String value) {
        exifRows.add(new String[]{label, value == null ? t("tidak ada") : value});
    }

    // ================= LAYAR INFO =================
    private void showInfo() {
        screen = Screen.INFO;
        savingClean = false;
        cleanCard = null;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setPadding(dp(20), dp(24), dp(20), dp(20));

        LinearLayout head = new LinearLayout(this);
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(Gravity.CENTER_VERTICAL);
        head.addView(backButton(onClick(ACT_HOME)));
        TextView title = text(t("Info Foto"), 24, TEXT, true);
        title.setPadding(dp(10), 0, 0, 0);
        head.addView(title, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        head.addView(langButton());
        root.addView(head);

        ScrollView scroll = new ScrollView(this);
        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setPadding(0, dp(16), 0, dp(8));

        ImageView preview = new ImageView(this);
        preview.setImageBitmap(work);
        preview.setAdjustViewBounds(true);
        preview.setScaleType(ImageView.ScaleType.FIT_CENTER);
        preview.setBackground(rounded(CARD, 18));
        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(260));
        body.addView(preview, pp);

        if (tagCount == 0) {
            TextView none = text(t("Tidak ditemukan EXIF di foto ini."), 14, ACCENT, false);
            none.setPadding(0, dp(14), 0, 0);
            body.addView(none);
        }
        LinearLayout table = new LinearLayout(this);
        table.setOrientation(LinearLayout.VERTICAL);
        table.setBackground(rounded(CARD, 18));
        table.setPadding(dp(16), dp(8), dp(16), dp(8));
        LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tp.topMargin = dp(14);
        for (String[] row : exifRows) {
            LinearLayout r = new LinearLayout(this);
            r.setOrientation(LinearLayout.HORIZONTAL);
            r.setPadding(0, dp(7), 0, dp(7));
            TextView l = text(t(row[0]), 14, MUTED, false);
            r.addView(l, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView val = text(row[1], 14, TEXT, true);
            val.setGravity(Gravity.END);
            r.addView(val, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1.2f));
            table.addView(r);
        }
        body.addView(table, tp);
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        cleanCard = actionCard(R.drawable.ic_shield, t("Bersihkan Metadata"),
                t("Simpan salinan tanpa metadata ke galeri. Foto asli tetap utuh."),
                onClick(ACT_SAVE_CLEAN));
        root.addView(cleanCard);
        root.addView(actionCard(R.drawable.ic_blur, t("Tutupi Area"),
                t("Coret area sensitif (plat, wajah, nomor rumah). Metadata juga ikut terhapus saat disimpan, jadi cukup sekali edit."),
                onClick(ACT_EDITOR)));
        TextView change = text(t("Ganti Foto"), 15, ACCENT, true);
        change.setGravity(Gravity.CENTER);
        change.setPadding(0, dp(14), 0, dp(4));
        change.setOnClickListener(onClick(ACT_PICK));
        root.addView(change);

        setContentView(root);
        animateIn(head, 0); animateIn(scroll, 1);
    }

    private View backButton(View.OnClickListener click) {
        ImageView iv = new ImageView(this);
        iv.setImageResource(R.drawable.ic_back);
        iv.setColorFilter(TEXT);
        iv.setBackground(rounded(CARD, 12));
        iv.setPadding(dp(9), dp(9), dp(9), dp(9));
        iv.setOnClickListener(click);
        iv.setLayoutParams(new LinearLayout.LayoutParams(dp(42), dp(42)));
        return iv;
    }

    private View actionCard(int iconRes, String title, String desc, View.OnClickListener click) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.HORIZONTAL);
        card.setGravity(Gravity.CENTER_VERTICAL);
        card.setBackground(rounded(CARD, 18));
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        ImageView ic = new ImageView(this);
        ic.setImageResource(iconRes);
        ic.setColorFilter(ACCENT);
        card.addView(ic, new LinearLayout.LayoutParams(dp(30), dp(30)));
        LinearLayout texts = new LinearLayout(this);
        texts.setOrientation(LinearLayout.VERTICAL);
        texts.setPadding(dp(14), 0, 0, 0);
        texts.addView(text(title, 17, TEXT, true));
        TextView d = text(desc, 13, MUTED, false);
        d.setPadding(0, dp(3), 0, 0);
        texts.addView(d);
        card.addView(texts, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        card.setOnClickListener(click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(12);
        card.setLayoutParams(lp);
        return card;
    }

    // ================= SIMPAN KE GALERI =================
    private void setCleanEnabled(boolean enabled) {
        if (cleanCard != null) {
            cleanCard.setEnabled(enabled);
            cleanCard.setClickable(enabled);
            cleanCard.setAlpha(enabled ? 1f : 0.45f);
        }
    }

    private void saveClean(Bitmap bmp, int kind) {
        if (bmp == null) return;
        if (kind == 1) {
            if (savingClean) return;   // sekali tekan saja, tidak bisa di-spam
            savingClean = true;
            setCleanEnabled(false);
        }
        if (Build.VERSION.SDK_INT <= 28
                && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        != PackageManager.PERMISSION_GRANTED) {
            pendingSave = kind;
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE},
                    REQ_STORAGE);
            return;
        }
        doSave(bmp, kind);
    }

    @Override public void onRequestPermissionsResult(int req, String[] perms, int[] grants) {
        super.onRequestPermissionsResult(req, perms, grants);
        if (req == REQ_STORAGE) {
            if (grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED) {
                if (pendingSave == 1) doSave(work, 1);
                else if (pendingSave == 2) doSave(editorBmp, 2);
            } else {
                toast(t("Izin penyimpanan ditolak, salinan tidak bisa disimpan ke galeri."));
                if (pendingSave == 1) { savingClean = false; setCleanEnabled(true); }
            }
            pendingSave = 0;
        }
    }

    private void doSave(Bitmap bmp, int kind) {
        if (bmp == null) return;
        String name = "SapuJejak_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
                .format(new Date()) + ".jpg";
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues cv = new ContentValues();
                cv.put(MediaStore.Images.Media.DISPLAY_NAME, name);
                cv.put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg");
                cv.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/SapuJejak");
                cv.put(MediaStore.Images.Media.IS_PENDING, 1);
                Uri uri = getContentResolver().insert(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI, cv);
                if (uri == null) throw new Exception("MediaStore");
                try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                    if (out == null || !bmp.compress(Bitmap.CompressFormat.JPEG, 95, out)) {
                        throw new Exception("compress");
                    }
                }
                cv.clear();
                cv.put(MediaStore.Images.Media.IS_PENDING, 0);
                getContentResolver().update(uri, cv, null, null);
            } else {
                File dir = new File(Environment.getExternalStoragePublicDirectory(
                        Environment.DIRECTORY_PICTURES), "SapuJejak");
                if (!dir.exists() && !dir.mkdirs()) throw new Exception("folder");
                File f = new File(dir, name);
                try (OutputStream out = new FileOutputStream(f)) {
                    if (!bmp.compress(Bitmap.CompressFormat.JPEG, 95, out)) {
                        throw new Exception("compress");
                    }
                }
                MediaScannerConnection.scanFile(this,
                        new String[]{f.getAbsolutePath()},
                        new String[]{"image/jpeg"}, null);
            }
            toast(kind == 1
                    ? t("Salinan bersih tersimpan di galeri (Pictures/SapuJejak).")
                    : t("Hasil tersimpan di galeri (Pictures/SapuJejak), metadata bersih."));
            if (kind == 1) {
                // selesai sekali jalan: langsung kembali ke Beranda
                savingClean = false;
                showHome();
            } else {
                // tersimpan: Simpan nonaktif lagi sampai ada perubahan baru
                cleanStateId = editorStateId;
                updateSaveUi();
            }
        } catch (Exception e) {
            toast(t("Gagal menyimpan: ") + e.getMessage());
            if (kind == 1) { savingClean = false; setCleanEnabled(true); }
        }
    }

    // ================= EDITOR =================
    private void showEditor() {
        screen = Screen.EDITOR;
        if (editorBmp == null || editorSource != work) {
            if (editorBmp != null) editorBmp.recycle();
            editorBmp = work.copy(Bitmap.Config.ARGB_8888, true);
            editorSource = work;
            undoStack.clear();
            redoStack.clear();
            editorStateId = ++nextStateId;
            cleanStateId = editorStateId;
            editorOriginal = true;
            blurredBmp = null; blurredStrength = -1;
        }
        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xFF05080C);

        editorView = new EditorView();
        root.addView(editorView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // bilah atas: kembali (kiri), Undo/Redo (tengah), penanda metadata (kanan)
        LinearLayout top = new LinearLayout(this);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(14), dp(14), dp(14), dp(8));
        top.addView(backButton(onClick(ACT_INFO)));
        LinearLayout undoRedo = new LinearLayout(this);
        undoRedo.setOrientation(LinearLayout.HORIZONTAL);
        undoRedo.setGravity(Gravity.CENTER);
        undoBtn = topIconButton(R.drawable.ic_undo, t("Undo"), onClick(ACT_UNDO));
        redoBtn = topIconButton(R.drawable.ic_redo, t("Redo"), onClick(ACT_REDO));
        undoRedo.addView(undoBtn);
        LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(dp(42), dp(42));
        rlp.leftMargin = dp(10);
        redoBtn.setLayoutParams(rlp);
        undoRedo.addView(redoBtn);
        top.addView(undoRedo, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        tagMarker = text("", 12, TEXT, true);
        tagMarker.setBackground(rounded(0xCC1A2431, 12));
        tagMarker.setPadding(dp(10), dp(8), dp(10), dp(8));
        tagMarker.setSingleLine(true);
        top.addView(tagMarker);
        updateTagMarker();
        updateUndoRedoUi();
        FrameLayout.LayoutParams topLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        topLp.gravity = Gravity.TOP;
        root.addView(top, topLp);

        // panel bawah: slider kontekstual + baris alat
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackground(rounded(0xF21A2431, 22));
        panel.setPadding(dp(14), dp(10), dp(14), dp(10));
        sliderBox = new LinearLayout(this);
        sliderBox.setOrientation(LinearLayout.VERTICAL);
        panel.addView(sliderBox);
        HorizontalScrollView hsv = new HorizontalScrollView(this);
        hsv.setHorizontalScrollBarEnabled(false);
        toolRow = new LinearLayout(this);
        toolRow.setOrientation(LinearLayout.HORIZONTAL);
        hsv.addView(toolRow);
        panel.addView(hsv);
        FrameLayout.LayoutParams panelLp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        panelLp.gravity = Gravity.BOTTOM;
        panelLp.setMargins(dp(10), 0, dp(10), dp(10));
        root.addView(panel, panelLp);

        setContentView(root);
        rebuildTools();
        rebuildSliders();
        panel.setTranslationY(dp(60));
        panel.setAlpha(0f);
        panel.animate().translationY(0f).alpha(1f).setDuration(300)
                .setInterpolator(new DecelerateInterpolator()).start();
    }

    private void updateTagMarker() {
        if (tagMarker == null) return;
        tagMarker.setText(tagCount > 0
                ? tagCount + " " + t("tag metadata")
                : t("Metadata bersih"));
    }

    private View toolButton(int iconRes, String label, boolean active, View.OnClickListener click) {
        LinearLayout b = new LinearLayout(this);
        b.setOrientation(LinearLayout.VERTICAL);
        b.setGravity(Gravity.CENTER);
        b.setPadding(dp(10), dp(7), dp(10), dp(7));
        if (active) b.setBackground(rounded(BLUE, 14));
        ImageView ic = new ImageView(this);
        ic.setImageResource(iconRes);
        ic.setColorFilter(active ? Color.WHITE : 0xFFCFD8E3);
        b.addView(ic, new LinearLayout.LayoutParams(dp(26), dp(26)));
        TextView l = text(label, 11, active ? Color.WHITE : 0xFFCFD8E3, active);
        l.setPadding(0, dp(3), 0, 0);
        l.setSingleLine(true);
        l.setGravity(Gravity.CENTER);
        b.addView(l);
        b.setMinimumWidth(dp(58));
        b.setOnClickListener(click);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.rightMargin = dp(4);
        b.setLayoutParams(lp);
        return b;
    }

    private void rebuildTools() {
        if (toolRow == null) return;
        toolRow.removeAllViews();
        toolRow.addView(toolButton(R.drawable.ic_blur, t("Blur"), tool == Tool.BLUR && !zoomMode,
                onClick(ACT_BLUR)));
        toolRow.addView(toolButton(R.drawable.ic_mosaic, t("Mosaik"), tool == Tool.MOSAIK && !zoomMode,
                onClick(ACT_MOSAIK)));
        toolRow.addView(toolButton(R.drawable.ic_solid, t("Solid"), tool == Tool.SOLID && !zoomMode,
                onClick(ACT_SOLID)));
        toolRow.addView(toolButton(R.drawable.ic_eraser, t("Hapus"), tool == Tool.HAPUS && !zoomMode,
                onClick(ACT_HAPUS)));
        toolRow.addView(toolButton(R.drawable.ic_zoom, t("Perbesar"), zoomMode, onClick(ACT_ZOOM)));
        toolRow.addView(toolButton(R.drawable.ic_reset, t("Reset"), false, onClick(ACT_RESET)));
        saveBtn = toolButton(R.drawable.ic_save, t("Simpan"), false,
                onClick(ACT_SAVE_EDITOR));
        toolRow.addView(saveBtn);
        updateSaveUi();
    }

    private boolean isSaveEnabled() {
        return editorStateId != cleanStateId;
    }

    private void updateSaveUi() {
        if (saveBtn == null) return;
        boolean on = isSaveEnabled();
        saveBtn.setEnabled(on);
        saveBtn.setClickable(on);
        saveBtn.setAlpha(on ? 1f : 0.35f);
    }

    private void selectTool(Tool newTool) {
        tool = newTool;
        zoomMode = false;
        if (newTool != Tool.SOLID) { pipetMode = false; pipetChosen = false; }
        rebuildTools();
        rebuildSliders();
        if (editorView != null) editorView.invalidate();
    }

    private void cancelPipet() {
        pipetMode = false;
        pipetChosen = false;
        pipetTouching = false;
        rebuildSliders();
        if (editorView != null) editorView.invalidate();
    }

    private void updatePipetUi() {
        if (pipetSwatch != null) {
            GradientDrawable sd = rounded(pipetColor, 8);
            sd.setStroke(dp(1), 0xFF5A6B80);
            pipetSwatch.setBackground(sd);
        }
        if (pipetLabel != null) {
            pipetLabel.setText(pipetChosen
                    ? t("Warna terpilih") + "  #" + String.format(Locale.US, "%06X", pipetColor & 0xFFFFFF)
                    : t("Geser untuk membidik warna, lalu tekan OK."));
        }
    }


    private View sliderRow(String label, int min, int max, int value, final int field) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        TextView l = text(label, 12, MUTED, false);
        row.addView(l, new LinearLayout.LayoutParams(dp(104),
                ViewGroup.LayoutParams.WRAP_CONTENT));
        SeekBar sb = new SeekBar(this);
        sb.setMax(max - min);
        sb.setProgress(value - min);
        TextView val = text(String.valueOf(value), 12, TEXT, true);
        val.setGravity(Gravity.END);
        sb.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar s, int p, boolean fromUser) {
                int v = p + min;
                val.setText(String.valueOf(v));
                switch (field) {
                    case 0: vUkuran = v; break;
                    case 1: vKekuatan = v; break;
                    case 2: vTepian = v; break;
                    case 3: vPiksel = v; break;
                    case 4: vOffset = v; break;
                }
                if (fromUser && (field == 0 || field == 2 || field == 4) && editorView != null) {
                    editorView.showBrushPreview();
                }
            }
            @Override public void onStartTrackingTouch(SeekBar s) { }
            @Override public void onStopTrackingTouch(SeekBar s) { }
        });
        row.addView(sb, new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.addView(val, new LinearLayout.LayoutParams(dp(36),
                ViewGroup.LayoutParams.WRAP_CONTENT));
        return row;
    }

    private void rebuildSliders() {
        if (sliderBox == null) return;
        sliderBox.removeAllViews();
        pipetSwatch = null;
        pipetLabel = null;
        if (pipetMode) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPadding(0, dp(2), 0, dp(2));
            pipetSwatch = new View(this);
            row.addView(pipetSwatch, new LinearLayout.LayoutParams(dp(38), dp(30)));
            pipetLabel = text("", 13, TEXT, true);
            pipetLabel.setPadding(dp(10), 0, dp(6), 0);
            row.addView(pipetLabel, new LinearLayout.LayoutParams(0,
                    ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
            TextView ok = text("OK", 14, Color.WHITE, true);
            ok.setPadding(dp(16), dp(8), dp(16), dp(8));
            ok.setBackground(rounded(BLUE, 10));
            ok.setOnClickListener(onClick(ACT_PIPET_OK));
            row.addView(ok);
            TextView cancel = text(t("Batal"), 14, TEXT, true);
            cancel.setPadding(dp(14), dp(8), dp(14), dp(8));
            cancel.setBackground(rounded(CARD2, 10));
            LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            clp.leftMargin = dp(8);
            row.addView(cancel, clp);
            cancel.setOnClickListener(onClick(ACT_PIPET_CANCEL));
            sliderBox.addView(row);
            sliderBox.addView(sliderRow(t("Offset"), 0, 180, vOffset, 4));
            updatePipetUi();
            return;
        }
        sliderBox.addView(sliderRow(t("Ukuran"), 16, 220, vUkuran, 0));
        if (tool == Tool.BLUR) {
            sliderBox.addView(sliderRow(t("Kekuatan"), 5, 100, vKekuatan, 1));
            sliderBox.addView(sliderRow(t("Kehalusan Tepian"), 0, 100, vTepian, 2));
        } else if (tool == Tool.MOSAIK) {
            // mosaik: kuas kotak, sel statis; tanpa kehalusan tepian
            sliderBox.addView(sliderRow(t("Ukuran Piksel"), 6, 90, vPiksel, 3));
        } else if (tool == Tool.HAPUS) {
            sliderBox.addView(sliderRow(t("Kehalusan Tepian"), 0, 100, vTepian, 2));
        } else {
            sliderBox.addView(sliderRow(t("Kehalusan Tepian"), 0, 100, vTepian, 2));
            LinearLayout colorRow = new LinearLayout(this);
            colorRow.setOrientation(LinearLayout.HORIZONTAL);
            colorRow.setGravity(Gravity.CENTER_VERTICAL);
            colorRow.setPadding(0, dp(4), 0, dp(2));
            View swatch = new View(this);
            GradientDrawable sd = rounded(solidColor, 8);
            sd.setStroke(dp(1), 0xFF5A6B80);
            swatch.setBackground(sd);
            colorRow.addView(swatch, new LinearLayout.LayoutParams(dp(34), dp(26)));
            TextView colorBtn = text(t("Warna"), 13, ACCENT, true);
            colorBtn.setPadding(dp(12), dp(6), dp(12), dp(6));
            colorBtn.setBackground(rounded(CARD2, 10));
            LinearLayout.LayoutParams cbp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            cbp.leftMargin = dp(10);
            colorRow.addView(colorBtn, cbp);
            colorBtn.setOnClickListener(onClick(ACT_COLOR));
            LinearLayout pipetBtn = new LinearLayout(this);
            pipetBtn.setOrientation(LinearLayout.HORIZONTAL);
            pipetBtn.setGravity(Gravity.CENTER_VERTICAL);
            pipetBtn.setPadding(dp(10), dp(5), dp(12), dp(5));
            pipetBtn.setBackground(rounded(pipetMode ? BLUE : CARD2, 10));
            ImageView pic = new ImageView(this);
            pic.setImageResource(R.drawable.ic_pipet);
            pic.setColorFilter(Color.WHITE);
            pipetBtn.addView(pic, new LinearLayout.LayoutParams(dp(18), dp(18)));
            TextView pl = text(t("Pipet"), 13, Color.WHITE, true);
            pl.setPadding(dp(6), 0, 0, 0);
            pipetBtn.addView(pl);
            LinearLayout.LayoutParams pbp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            pbp.leftMargin = dp(10);
            colorRow.addView(pipetBtn, pbp);
            pipetBtn.setOnClickListener(onClick(ACT_PIPET));
            sliderBox.addView(colorRow);
        }
        sliderBox.addView(sliderRow(t("Offset"), 0, 180, vOffset, 4));
    }

    private void pickColorDialog() {
        final int[] colors = {
                Color.BLACK, Color.WHITE, 0xFF616161, 0xFFBDBDBD,
                0xFFE53935, 0xFFFB8C00, 0xFFFDD835, 0xFF43A047,
                0xFF00ACC1, 0xFF1E88E5, 0xFF3949AB, 0xFF8E24AA,
                0xFF6D4C41, 0xFFD7CCC8, 0xFF90A4AE, 0xFF263238,
        };
        LinearLayout grid = new LinearLayout(this);
        grid.setOrientation(LinearLayout.VERTICAL);
        grid.setPadding(dp(18), dp(12), dp(18), dp(6));
        AlertDialog[] holder = new AlertDialog[1];
        for (int r = 0; r < 4; r++) {
            LinearLayout row = new LinearLayout(this);
            row.setOrientation(LinearLayout.HORIZONTAL);
            for (int c = 0; c < 4; c++) {
                final int col = colors[r * 4 + c];
                View cell = new View(this);
                GradientDrawable gd = rounded(col, 10);
                gd.setStroke(dp(1), 0xFF9E9E9E);
                cell.setBackground(gd);
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(52), dp(52));
                lp.setMargins(dp(5), dp(5), dp(5), dp(5));
                cell.setLayoutParams(lp);
                cell.setOnClickListener(new View.OnClickListener() {
                    @Override public void onClick(View v) {
                        solidColor = col;
                        pipetMode = false;
                        pipetChosen = false;
                        if (holder[0] != null) holder[0].dismiss();
                        rebuildSliders();
                    }
                });
                row.addView(cell);
            }
            grid.addView(row);
        }
        holder[0] = new AlertDialog.Builder(this)
                .setTitle(t("Pilih warna solid"))
                .setView(grid)
                .setNegativeButton(t("Batal"), null)
                .create();
        holder[0].show();
    }

    // ================= UNDO / REDO / RESET =================
    private View topIconButton(int iconRes, String desc, View.OnClickListener click) {
        ImageView iv = new ImageView(this);
        iv.setImageResource(iconRes);
        iv.setColorFilter(TEXT);
        iv.setBackground(rounded(0xCC1A2431, 12));
        iv.setPadding(dp(9), dp(9), dp(9), dp(9));
        iv.setContentDescription(desc);
        iv.setOnClickListener(click);
        iv.setLayoutParams(new LinearLayout.LayoutParams(dp(42), dp(42)));
        return iv;
    }

    private void updateUndoRedoUi() {
        if (undoBtn != null) {
            boolean on = !undoStack.isEmpty();
            undoBtn.setEnabled(on);
            undoBtn.setAlpha(on ? 1f : 0.35f);
        }
        if (redoBtn != null) {
            boolean on = !redoStack.isEmpty();
            redoBtn.setEnabled(on);
            redoBtn.setAlpha(on ? 1f : 0.35f);
        }
    }

    private byte[] snapshotEditor() {
        try {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            editorBmp.compress(Bitmap.CompressFormat.JPEG, 90, bos);
            return bos.toByteArray();
        } catch (OutOfMemoryError ignored) { return null; }
    }

    private void pushUndo() {
        byte[] data = snapshotEditor();
        if (data != null) {
            undoStack.push(new Snapshot(data, editorStateId, editorOriginal));
            while (undoStack.size() > 10) undoStack.removeLast();
        }
        redoStack.clear();   // coretan baru membatalkan riwayat maju
        updateUndoRedoUi();
    }

    private boolean restoreEditor(byte[] data) {
        Bitmap bmp = BitmapFactory.decodeByteArray(data, 0, data.length);
        if (bmp == null) return false;
        Bitmap mutable = bmp.copy(Bitmap.Config.ARGB_8888, true);
        bmp.recycle();
        if (editorBmp != null) editorBmp.recycle();
        editorBmp = mutable;
        if (editorView != null) editorView.invalidate();
        return true;
    }

    private void doUndo() {
        if (undoStack.isEmpty()) return;
        byte[] current = snapshotEditor();
        Snapshot snap = undoStack.pop();
        if (!restoreEditor(snap.data)) { updateUndoRedoUi(); return; }
        if (current != null) {
            redoStack.push(new Snapshot(current, editorStateId, editorOriginal));
            while (redoStack.size() > 10) redoStack.removeLast();
        }
        editorStateId = snap.stateId;
        editorOriginal = snap.original;
        updateUndoRedoUi();
        updateSaveUi();
    }

    private void doRedo() {
        if (redoStack.isEmpty()) return;
        byte[] current = snapshotEditor();
        Snapshot snap = redoStack.pop();
        if (!restoreEditor(snap.data)) { updateUndoRedoUi(); return; }
        if (current != null) {
            undoStack.push(new Snapshot(current, editorStateId, editorOriginal));
            while (undoStack.size() > 10) undoStack.removeLast();
        }
        editorStateId = snap.stateId;
        editorOriginal = snap.original;
        updateUndoRedoUi();
        updateSaveUi();
    }

    private void doReset() {
        if (editorOriginal) {
            // belum ada coretan: tidak ada yang perlu di-reset
            toast(t("Coretan dihapus semua."));
            return;
        }
        pushUndo();
        if (editorBmp != null) editorBmp.recycle();
        editorBmp = work.copy(Bitmap.Config.ARGB_8888, true);
        editorStateId = ++nextStateId;
        cleanStateId = editorStateId;   // kembali bersih: Simpan nonaktif
        editorOriginal = true;
        updateSaveUi();
        if (editorView != null) editorView.invalidate();
        toast(t("Coretan dihapus semua."));
    }

    @Override public void onBackPressed() {
        if (screen == Screen.EDITOR && pipetMode) cancelPipet();
        else if (screen == Screen.EDITOR) showInfo();
        else if (screen == Screen.INFO) showHome();
        else super.onBackPressed();
    }

    // ================= EFEK CORETAN =================
    /** Salinan terblur kuat: perkecil jauh lalu besarkan lagi + box blur. */
    private Bitmap blurred() {
        if (blurredBmp != null && blurredStrength == vKekuatan
                && blurredBmp.getWidth() == work.getWidth()) return blurredBmp;
        if (blurredBmp != null) blurredBmp.recycle();
        int divisor = 4 + vKekuatan / 4;              // 5..29
        int sw = Math.max(8, work.getWidth() / divisor);
        int sh = Math.max(8, work.getHeight() / divisor);
        Bitmap small = Bitmap.createScaledBitmap(editorBmp, sw, sh, true);
        small = boxBlur(small, 2 + vKekuatan / 25);
        blurredBmp = Bitmap.createScaledBitmap(small,
                editorBmp.getWidth(), editorBmp.getHeight(), true);
        if (small != blurredBmp) small.recycle();
        blurredStrength = vKekuatan;
        return blurredBmp;
    }

    static Bitmap boxBlur(Bitmap src, int radius) {
        int w = src.getWidth(), h = src.getHeight();
        int[] px = new int[w * h];
        src.getPixels(px, 0, w, 0, 0, w, h);
        int[] tmp = new int[w * h];
        for (int pass = 0; pass < 2; pass++) {
            // horizontal
            for (int y = 0; y < h; y++) {
                int sr = 0, sg = 0, sb = 0, n = 0;
                for (int x = -radius; x <= radius; x++) {
                    int cx = Math.max(0, Math.min(w - 1, x));
                    int c = px[y * w + cx];
                    sr += Color.red(c); sg += Color.green(c); sb += Color.blue(c); n++;
                }
                for (int x = 0; x < w; x++) {
                    tmp[y * w + x] = Color.rgb(sr / n, sg / n, sb / n);
                    int outX = Math.max(0, x - radius);
                    int inX = Math.min(w - 1, x + radius + 1);
                    int co = px[y * w + outX], ci = px[y * w + inX];
                    sr += Color.red(ci) - Color.red(co);
                    sg += Color.green(ci) - Color.green(co);
                    sb += Color.blue(ci) - Color.blue(co);
                }
            }
            // vertikal
            for (int x = 0; x < w; x++) {
                int sr = 0, sg = 0, sb = 0, n = 0;
                for (int y = -radius; y <= radius; y++) {
                    int cy = Math.max(0, Math.min(h - 1, y));
                    int c = tmp[cy * w + x];
                    sr += Color.red(c); sg += Color.green(c); sb += Color.blue(c); n++;
                }
                for (int y = 0; y < h; y++) {
                    px[y * w + x] = Color.rgb(sr / n, sg / n, sb / n);
                    int outY = Math.max(0, y - radius);
                    int inY = Math.min(h - 1, y + radius + 1);
                    int co = tmp[outY * w + x], ci = tmp[inY * w + x];
                    sr += Color.red(ci) - Color.red(co);
                    sg += Color.green(ci) - Color.green(co);
                    sb += Color.blue(ci) - Color.blue(co);
                }
            }
        }
        Bitmap out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888);
        out.setPixels(px, 0, w, 0, 0, w, h);
        if (out != src) src.recycle();
        return out;
    }

    /**
     * Cap kuas Blur/Solid/Hapus: LINGKARAN bertepian halus, dicampur
     * langsung per piksel ke editorBmp.
     *
     * Cara lama (saveLayer persegi + mask radial DST_IN per cap)
     * meninggalkan artefak kisi: batas persegi tiap layer cap tampak
     * sebagai garis jahitan samar di hasil coretan, berulang seirama
     * langkah interpolasi cap. Pencampuran piksel langsung tidak punya
     * batas layer sama sekali; alpha radial smootherstep membuat coretan
     * panjang mulus tanpa pola periodik.
     *
     * Kehalusan tepian (v1.5): zona feather kini selebar slider penuh
     * (100 = gradien dari pusat kuas sampai tepi) dengan kurva
     * smootherstep (turunan nol di kedua ujung), dan cakupan alpha per
     * coretan (strokeCov) memastikan cap yang tumpang tindih tidak
     * menumpuk alpha: piksel hanya dicampur sampai alpha maksimum yang
     * diminta profil kuas. Tanpa itu, belasan cap yang melewati zona
     * tepian menjenuhkan alpha dan transisi menyempit jadi kasar.
     */
    private void stamp(float bx, float by, float radiusBmp) {
        if (tool == Tool.MOSAIK) { stampMosaic(bx, by, radiusBmp); return; }
        int w = editorBmp.getWidth(), h = editorBmp.getHeight();
        int x0 = Math.max(0, (int) Math.floor(bx - radiusBmp));
        int x1 = Math.min(w - 1, (int) Math.ceil(bx + radiusBmp));
        int y0 = Math.max(0, (int) Math.floor(by - radiusBmp));
        int y1 = Math.min(h - 1, (int) Math.ceil(by + radiusBmp));
        if (x1 < x0 || y1 < y0) return;
        int rw = x1 - x0 + 1, rh = y1 - y0 + 1;
        if (stampDstBuf == null || stampDstBuf.length < rw * rh) {
            stampDstBuf = new int[rw * rh];
            stampSrcBuf = new int[rw * rh];
        }
        editorBmp.getPixels(stampDstBuf, 0, rw, x0, y0, rw, rh);
        Bitmap srcBmp = null;
        if (tool == Tool.BLUR) srcBmp = blurred();
        else if (tool == Tool.HAPUS) srcBmp = work; // kembalikan piksel asli
        if (srcBmp != null) srcBmp.getPixels(stampSrcBuf, 0, rw, x0, y0, rw, rh);

        float feather = vTepian / 100f;               // 0 = tepian keras
        float inner = radiusBmp * (1f - feather);
        float span = Math.max(1.5f, radiusBmp - inner);
        ensureCoverage(w, h);
        int solid = solidColor;
        for (int y = y0; y <= y1; y++) {
            float dy = (y + 0.5f) - by;
            int rowOff = (y - y0) * rw;
            for (int x = x0; x <= x1; x++) {
                float dx = (x + 0.5f) - bx;
                float d = (float) Math.sqrt(dx * dx + dy * dy);
                if (d >= radiusBmp) continue;
                int want;
                if (d <= inner) {
                    want = 255;
                } else {
                    float t = (radiusBmp - d) / span;   // 1 di inti, 0 di tepi
                    if (t <= 0f) continue;
                    if (t > 1f) t = 1f;
                    // smootherstep: 6t^5-15t^4+10t^3, mulus di kedua ujung
                    float sm = t * t * t * (t * (t * 6f - 15f) + 10f);
                    want = (int) (255f * sm + 0.5f);
                    if (want <= 0) continue;
                }
                // hanya campur sampai alpha maksimum profil kuas:
                // cap berikutnya di piksel yang sama tidak menumpuk
                int covIdx = y * w + x;
                int cov = strokeCov[covIdx] & 0xFF;
                if (want <= cov) continue;
                int a = ((want - cov) * 255 + (255 - cov) / 2) / (255 - cov);
                strokeCov[covIdx] = (byte) want;
                if (!covTouched) {
                    covTouched = true;
                    covMinX = covMaxX = x;
                    covMinY = covMaxY = y;
                } else {
                    if (x < covMinX) covMinX = x;
                    if (x > covMaxX) covMaxX = x;
                    if (y < covMinY) covMinY = y;
                    if (y > covMaxY) covMaxY = y;
                }
                int i = rowOff + (x - x0);
                int dst = stampDstBuf[i];
                int src = (srcBmp != null) ? stampSrcBuf[i] : solid;
                if (a >= 255) {
                    stampDstBuf[i] = 0xFF000000 | (src & 0xFFFFFF);
                } else {
                    int ia = 255 - a;
                    int r = (((src >> 16) & 0xFF) * a + ((dst >> 16) & 0xFF) * ia + 127) / 255;
                    int g = (((src >> 8) & 0xFF) * a + ((dst >> 8) & 0xFF) * ia + 127) / 255;
                    int b = ((src & 0xFF) * a + (dst & 0xFF) * ia + 127) / 255;
                    stampDstBuf[i] = 0xFF000000 | (r << 16) | (g << 8) | b;
                }
            }
        }
        editorBmp.setPixels(stampDstBuf, 0, rw, x0, y0, rw, rh);
    }

    /** Siapkan buffer cakupan alpha coretan (dipakai ulang antar coretan). */
    private void ensureCoverage(int w, int h) {
        if (strokeCov == null || covW != w || covH != h) {
            strokeCov = new byte[w * h];
            covW = w;
            covH = h;
            covTouched = false;
        }
    }

    /** Coretan baru: kosongkan cakupan alpha coretan sebelumnya. */
    private void beginStrokeCoverage() {
        if (strokeCov != null && covTouched) {
            for (int y = covMinY; y <= covMaxY; y++) {
                int off = y * covW + covMinX;
                java.util.Arrays.fill(strokeCov, off, off + (covMaxX - covMinX + 1),
                        (byte) 0);
            }
        }
        covTouched = false;
    }

    /**
     * Mosaik STATIS berkisi global: sel-sel sejajar koordinat bitmap
     * asli (selaras kelipatan Ukuran Piksel dari titik 0,0), warna sel =
     * rata-rata piksel ASLI (work) di sel itu, di-cache per ukuran sel.
     * Kuasnya KOTAK (sisi 2*radius): sel yang tersentuh kotak kuas
     * dibuka dengan warna statisnya. Menyapu ulang area yang sama tidak
     * mengubah apa pun; hasil hanya berubah bila Ukuran Piksel diganti
     * (kisi + cache dihitung ulang).
     */
    private void stampMosaic(float bx, float by, float radiusBmp) {
        int cell = Math.max(4, vPiksel);
        int w = editorBmp.getWidth(), h = editorBmp.getHeight();
        if (mosaicWorkRef != work || mosaicCell != cell
                || mosaicCols != (w + cell - 1) / cell
                || mosaicRows != (h + cell - 1) / cell) {
            mosaicWorkRef = work;
            mosaicCell = cell;
            mosaicCols = (w + cell - 1) / cell;
            mosaicRows = (h + cell - 1) / cell;
            mosaicColors = new int[mosaicCols * mosaicRows];
            mosaicDone = new boolean[mosaicCols * mosaicRows];
        }
        int cx0 = Math.max(0, (int) Math.floor((bx - radiusBmp) / cell));
        int cx1 = Math.min(mosaicCols - 1, (int) Math.floor((bx + radiusBmp) / cell));
        int cy0 = Math.max(0, (int) Math.floor((by - radiusBmp) / cell));
        int cy1 = Math.min(mosaicRows - 1, (int) Math.floor((by + radiusBmp) / cell));
        if (cx1 < cx0 || cy1 < cy0) return;
        Canvas canvas = new Canvas(editorBmp);
        Paint p = new Paint();
        for (int cy = cy0; cy <= cy1; cy++) {
            for (int cx = cx0; cx <= cx1; cx++) {
                p.setColor(mosaicCellColor(cx, cy, cell, w, h));
                canvas.drawRect(cx * cell, cy * cell,
                        Math.min(w, (cx + 1) * cell), Math.min(h, (cy + 1) * cell), p);
            }
        }
    }

    /** Warna statis satu sel: rata-rata piksel asli work di sel itu (cache). */
    private int mosaicCellColor(int cx, int cy, int cell, int w, int h) {
        int idx = cy * mosaicCols + cx;
        if (mosaicDone[idx]) return mosaicColors[idx];
        int gx = cx * cell, gy = cy * cell;
        int cw = Math.min(cell, w - gx), ch = Math.min(cell, h - gy);
        if (stampSrcBuf == null || stampSrcBuf.length < cw) stampSrcBuf = new int[cw];
        long sr = 0, sg = 0, sb = 0;
        for (int y = gy; y < gy + ch; y++) {
            work.getPixels(stampSrcBuf, 0, cw, gx, y, cw, 1);
            for (int x = 0; x < cw; x++) {
                int c = stampSrcBuf[x];
                sr += (c >> 16) & 0xFF;
                sg += (c >> 8) & 0xFF;
                sb += c & 0xFF;
            }
        }
        long n = (long) cw * ch;
        int color = 0xFF000000 | ((int) (sr / n) << 16)
                | ((int) (sg / n) << 8) | (int) (sb / n);
        mosaicColors[idx] = color;
        mosaicDone[idx] = true;
        return color;
    }

    // ================= TAMPILAN EDITOR =================
    private class EditorView extends View {
        private float scale = 1f, fitScale = 1f;
        private float tx = 0f, ty = 0f;
        private boolean fitted = false;
        private final ScaleGestureDetector scaler;
        private float lastX, lastY;
        private float brushX = -1, brushY = -1;   // posisi lingkaran kuas di layar
        private float fingerX = -1, fingerY = -1; // posisi jari di layar
        private boolean touching = false;
        private boolean previewVisible = false;   // pratinjau ukuran/offset di tengah
        private final Runnable hidePreview = new Runnable() {
            @Override public void run() {
                previewVisible = false;
                invalidate();
            }
        };

        /** Tampilkan pratinjau titik jari + lingkaran kuas sesaat (slider digeser). */
        void showBrushPreview() {
            previewVisible = true;
            removeCallbacks(hidePreview);
            postDelayed(hidePreview, 1100);
            invalidate();
        }
        private boolean strokeStarted = false;
        private PointF lastStampBmp = null;

        EditorView() {
            super(MainActivity.this);
            scaler = new ScaleGestureDetector(MainActivity.this,
                    new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                        @Override public boolean onScale(ScaleGestureDetector d) {
                            float ns = Math.max(fitScale * 0.8f,
                                    Math.min(fitScale * 8f, scale * d.getScaleFactor()));
                            float f = ns / scale;
                            tx = d.getFocusX() - (d.getFocusX() - tx) * f;
                            ty = d.getFocusY() - (d.getFocusY() - ty) * f;
                            scale = ns;
                            invalidate();
                            return true;
                        }
                    });
        }

        private void fit() {
            if (editorBmp == null || getWidth() == 0) return;
            fitScale = Math.min((float) getWidth() / editorBmp.getWidth(),
                    (float) getHeight() / editorBmp.getHeight());
            scale = fitScale;
            tx = (getWidth() - editorBmp.getWidth() * scale) / 2f;
            ty = (getHeight() - editorBmp.getHeight() * scale) / 2f;
            fitted = true;
        }

        @Override protected void onSizeChanged(int w, int h, int ow, int oh) {
            super.onSizeChanged(w, h, ow, oh);
            if (!fitted) fit();
        }

        @Override protected void onDraw(Canvas c) {
            super.onDraw(c);
            if (editorBmp == null) return;
            if (!fitted) fit();
            Matrix m = new Matrix();
            m.postScale(scale, scale);
            m.postTranslate(tx, ty);
            Paint p = new Paint(Paint.FILTER_BITMAP_FLAG);
            c.drawBitmap(editorBmp, m, p);
            if (pipetMode && pipetTargetX >= 0) {
                drawPipetTarget(c);
            } else if (touching && brushX >= 0 && !zoomMode && !pipetMode) {
                drawBrushGuide(c, fingerX, fingerY, brushX, brushY);
            } else if (previewVisible && !zoomMode && !pipetMode) {
                // titik jari besar di tengah area foto yang terlihat,
                // lingkaran kuas tergeser ke atas sejauh offset
                float cx = getWidth() / 2f;
                float cy = getHeight() * 0.44f;
                drawBrushGuide(c, cx, cy, cx, cy - vOffset);
            }
        }

        /** Titik jari + garis penghubung + outline lingkaran kuas sebesar ukuran. */
        private void drawBrushGuide(Canvas c, float fx, float fy, float bx, float by) {
            Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeWidth(dp(1.5f));
            line.setColor(0xCCFFFFFF);
            line.setShadowLayer(dp(2), 0, 0, Color.BLACK);
            if (Math.abs(fy - by) > dp(4)) c.drawLine(fx, fy, bx, by, line);

            float r = vUkuran / 2f;
            Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
            fill.setColor(0x22FFFFFF);
            Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeWidth(dp(2));
            ring.setColor(Color.WHITE);
            ring.setShadowLayer(dp(2), 0, 0, Color.BLACK);
            if (tool == Tool.MOSAIK) {
                // kuas mosaik kotak: outline pratinjau juga kotak
                c.drawRect(bx - r, by - r, bx + r, by + r, fill);
                c.drawRect(bx - r, by - r, bx + r, by + r, ring);
            } else {
                c.drawCircle(bx, by, r, fill);
                c.drawCircle(bx, by, r, ring);
            }
            // lingkaran inti (batas tepian halus) putus-putus
            float feather = vTepian / 100f;
            float innerR = r * (1f - feather);
            if (innerR < r - dp(3) && tool != Tool.MOSAIK) {
                Paint dash = new Paint(Paint.ANTI_ALIAS_FLAG);
                dash.setStyle(Paint.Style.STROKE);
                dash.setStrokeWidth(dp(1.2f));
                dash.setColor(0xAAFFFFFF);
                dash.setPathEffect(new DashPathEffect(new float[]{dp(5), dp(4)}, 0));
                c.drawCircle(bx, by, innerR, dash);
            }
            // titik besar penanda posisi jari
            Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
            dot.setColor(Color.WHITE);
            dot.setShadowLayer(dp(3), 0, 0, Color.BLACK);
            c.drawCircle(fx, fy, dp(9), dot);
            dot.setColor(BLUE);
            dot.clearShadowLayer();
            c.drawCircle(fx, fy, dp(5), dot);
        }

        /** Bidikan pipet: lingkaran + garis silang, titik jari, gelembung kaca pembesar warna. */
        private void drawPipetTarget(Canvas c) {
            float txp = pipetTargetX, typ = pipetTargetY;
            Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
            line.setStyle(Paint.Style.STROKE);
            line.setStrokeWidth(dp(1.5f));
            line.setColor(0xCCFFFFFF);
            line.setShadowLayer(dp(2), 0, 0, Color.BLACK);
            if (pipetFingerX >= 0 && Math.abs(pipetFingerY - typ) > dp(4)) {
                c.drawLine(pipetFingerX, pipetFingerY, txp, typ, line);
            }
            if (pipetFingerX >= 0) {
                Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
                dot.setColor(Color.WHITE);
                dot.setShadowLayer(dp(3), 0, 0, Color.BLACK);
                c.drawCircle(pipetFingerX, pipetFingerY, dp(7), dot);
                dot.setColor(0xFFE53935);
                dot.clearShadowLayer();
                c.drawCircle(pipetFingerX, pipetFingerY, dp(3.5f), dot);
            }
            // lingkaran bidik + garis silang
            float r = dp(27);
            Paint ring = new Paint(Paint.ANTI_ALIAS_FLAG);
            ring.setStyle(Paint.Style.STROKE);
            ring.setStrokeWidth(dp(2.5f));
            ring.setColor(0xFFE53935);
            ring.setShadowLayer(dp(2), 0, 0, Color.BLACK);
            c.drawCircle(txp, typ, r, ring);
            ring.setStrokeWidth(dp(1.8f));
            c.drawLine(txp - r - dp(8), typ, txp - dp(5), typ, ring);
            c.drawLine(txp + dp(5), typ, txp + r + dp(8), typ, ring);
            c.drawLine(txp, typ - r - dp(8), txp, typ - dp(5), ring);
            c.drawLine(txp, typ + dp(5), txp, typ + r + dp(8), ring);
            Paint center = new Paint(Paint.ANTI_ALIAS_FLAG);
            center.setColor(0xFFE53935);
            c.drawCircle(txp, typ, dp(2.5f), center);

            // gelembung pratinjau: kaca pembesar area bidik + cincin warna terpilih
            float br = dp(36);
            float bcx = Math.max(br + dp(6), Math.min(getWidth() - br - dp(6), txp));
            float bcy = typ - r - br - dp(16);
            if (bcy < br + dp(6)) bcy = typ + r + br + dp(16);
            PointF bp = toBitmap(txp, typ);
            c.save();
            Path clip = new Path();
            clip.addCircle(bcx, bcy, br, Path.Direction.CW);
            c.clipPath(clip);
            float zoom = scale * 3.5f;
            Matrix zm = new Matrix();
            zm.postScale(zoom, zoom);
            zm.postTranslate(bcx - bp.x * zoom, bcy - bp.y * zoom);
            Paint fp = new Paint(Paint.FILTER_BITMAP_FLAG);
            c.drawBitmap(editorBmp, zm, fp);
            c.restore();
            Paint bring = new Paint(Paint.ANTI_ALIAS_FLAG);
            bring.setStyle(Paint.Style.STROKE);
            bring.setStrokeWidth(dp(5));
            bring.setColor(pipetColor);
            bring.setShadowLayer(dp(3), 0, 0, Color.BLACK);
            c.drawCircle(bcx, bcy, br, bring);
            bring.setStrokeWidth(dp(1.5f));
            bring.setColor(Color.WHITE);
            bring.clearShadowLayer();
            c.drawCircle(bcx, bcy, br + dp(3), bring);
            // garis silang kecil di tengah gelembung
            Paint cross = new Paint(Paint.ANTI_ALIAS_FLAG);
            cross.setStyle(Paint.Style.STROKE);
            cross.setStrokeWidth(dp(1.5f));
            cross.setColor(0xFFE53935);
            c.drawLine(bcx - dp(7), bcy, bcx + dp(7), bcy, cross);
            c.drawLine(bcx, bcy - dp(7), bcx, bcy + dp(7), cross);
        }

        private void updatePipet(float sx, float sy) {
            pipetFingerX = sx;
            pipetFingerY = sy;
            pipetTargetX = sx;
            pipetTargetY = sy - vOffset;
            PointF bp = toBitmap(pipetTargetX, pipetTargetY);
            int px = Math.max(0, Math.min(editorBmp.getWidth() - 1, Math.round(bp.x)));
            int py = Math.max(0, Math.min(editorBmp.getHeight() - 1, Math.round(bp.y)));
            pipetColor = editorBmp.getPixel(px, py);
            pipetChosen = true;
            updatePipetUi();
            invalidate();
        }

        private PointF toBitmap(float sx, float sy) {
            return new PointF((sx - tx) / scale, (sy - ty) / scale);
        }

        private void paintAt(float sx, float sy) {
            fingerX = sx; fingerY = sy;
            float cx = sx, cy = sy - vOffset;
            brushX = cx; brushY = cy;
            PointF bp = toBitmap(cx, cy);
            float radiusBmp = (vUkuran / 2f) / scale;
            if (!strokeStarted) {
                boolean touches = bp.x + radiusBmp >= 0 && bp.y + radiusBmp >= 0
                        && bp.x - radiusBmp < editorBmp.getWidth()
                        && bp.y - radiusBmp < editorBmp.getHeight();
                if (!touches) {
                    // kuas belum menyentuh foto: belum ada perubahan
                    lastStampBmp = bp;
                    invalidate();
                    return;
                }
                pushUndo();
                strokeStarted = true;
                editorStateId = ++nextStateId;
                editorOriginal = false;
                updateSaveUi();
                beginStrokeCoverage();
                blurredStrength = -1; // blur mengikuti isi terbaru
            }
            if (lastStampBmp != null) {
                float dx = bp.x - lastStampBmp.x, dy = bp.y - lastStampBmp.y;
                float dist = (float) Math.hypot(dx, dy);
                float step = Math.max(2f, radiusBmp * (tool == Tool.MOSAIK ? 0.5f : 0.22f));
                int n = (int) Math.ceil(dist / step);
                for (int i = 1; i <= n; i++) {
                    stamp(lastStampBmp.x + dx * i / n, lastStampBmp.y + dy * i / n, radiusBmp);
                }
            } else {
                stamp(bp.x, bp.y, radiusBmp);
            }
            lastStampBmp = bp;
            invalidate();
        }

        @Override public boolean onTouchEvent(MotionEvent e) {
            scaler.onTouchEvent(e);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    lastX = e.getX(); lastY = e.getY();
                    touching = true;
                    strokeStarted = false;
                    lastStampBmp = null;
                    previewVisible = false;
                    removeCallbacks(hidePreview);
                    if (pipetMode) {
                        // mode pipet: hanya membidik warna, tidak pernah mengecat
                        pipetTouching = true;
                        updatePipet(e.getX(), e.getY());
                    } else if (!zoomMode) {
                        paintAt(e.getX(), e.getY());
                    }
                    return true;
                case MotionEvent.ACTION_POINTER_DOWN:
                    // dua jari: berhenti mencoret, beralih geser/zoom
                    lastStampBmp = null;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    if (pipetMode && e.getPointerCount() == 1) {
                        updatePipet(e.getX(), e.getY());
                    } else if (e.getPointerCount() >= 2 || zoomMode) {
                        if (e.getPointerCount() == 1 || zoomMode) {
                            tx += e.getX() - lastX;
                            ty += e.getY() - lastY;
                        }
                        invalidate();
                    } else if (!pipetMode) {
                        paintAt(e.getX(), e.getY());
                    }
                    lastX = e.getX(); lastY = e.getY();
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    touching = false;
                    brushX = brushY = -1;
                    fingerX = fingerY = -1;
                    lastStampBmp = null;
                    if (pipetMode) {
                        // lepas jari tidak menerapkan warna: menunggu OK/Batal,
                        // bidikan tetap terlihat
                        pipetTouching = false;
                        updatePipetUi();
                    }
                    invalidate();
                    return true;
                default:
                    return true;
            }
        }
    }
}
