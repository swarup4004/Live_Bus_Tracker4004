package com.example.myapplication;

import android.Manifest;
import android.animation.TypeEvaluator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Bundle;
import android.text.TextUtils;
import android.widget.Button;
import android.widget.EditText;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.core.content.res.ResourcesCompat;
import androidx.preference.PreferenceManager;

import com.google.android.material.floatingactionbutton.FloatingActionButton;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.database.DataSnapshot;
import com.google.firebase.database.DatabaseError;
import com.google.firebase.database.DatabaseReference;
import com.google.firebase.database.FirebaseDatabase;
import com.google.firebase.database.ValueEventListener;

import org.osmdroid.config.Configuration;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.util.MapTileIndex;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.Marker;
import org.osmdroid.views.overlay.mylocation.GpsMyLocationProvider;
import org.osmdroid.views.overlay.mylocation.MyLocationNewOverlay;
import org.osmdroid.tileprovider.MapTileProviderBasic;
import org.osmdroid.tileprovider.tilesource.OnlineTileSourceBase;
import org.osmdroid.tileprovider.tilesource.XYTileSource;
import org.osmdroid.views.overlay.TilesOverlay;
import org.osmdroid.views.overlay.compass.CompassOverlay;
import org.osmdroid.views.overlay.compass.InternalCompassOrientationProvider;
import org.osmdroid.views.overlay.ScaleBarOverlay;

import android.graphics.Color;
import android.util.Log;
import android.graphics.Bitmap;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.animation.LinearInterpolator;

import androidx.cardview.widget.CardView;
import androidx.core.app.NotificationCompat;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.location.Location;
import android.os.Build;

import java.util.Locale;

public class StudentDashboardActivity extends AppCompatActivity {

    private MapView map;
    private EditText etBusSearch;
    private Button btnSearch, btnLogout, btnStopTracking;
    private FloatingActionButton fabRecenter;
    private TextView tvStatus, tvConnectionStatus;
    private CardView cvSearch, cvTrackingInfo;
    private DatabaseReference mDatabase;
    private Marker busMarker;
    private MyLocationNewOverlay myLocationOverlay;
    private ValueEventListener locationListener;
    private String currentTrackedBus;
    private GeoPoint currentBusPos;
    private float lastKnownBusSpeed = 0.0f;
    private float averageSpeed = 0.0f;
    private int speedSamples = 0;
    private float lastDistance = -1f;
    private boolean isFirstFix = true;
    private boolean proximityNotificationSent = false;
    private ValueAnimator markerAnimator;

    private static final float ROAD_DISTANCE_FACTOR = 1.25f; // Buses follow roads, not straight lines
    private static final float MIN_ACCURATE_SPEED = 1.5f; // Speed below this is considered "stuck" or "at stop"
    private static final float DEFAULT_CITY_SPEED = 6.94f; // ~25 km/h fallback

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        FirebaseDatabase.getInstance(FirebaseConfig.DATABASE_URL).setPersistenceEnabled(true);
        Context ctx = getApplicationContext();
        Configuration.getInstance().load(ctx, PreferenceManager.getDefaultSharedPreferences(ctx));
        String uniqueUserAgent = "BusTrackerApp/1.0 (" + getPackageName() + ")";
        Configuration.getInstance().setUserAgentValue(uniqueUserAgent);

        setContentView(R.layout.activity_student_dashboard);

        mDatabase = FirebaseDatabase.getInstance(FirebaseConfig.DATABASE_URL).getReference();

        etBusSearch = findViewById(R.id.etBusSearch);
        btnSearch = findViewById(R.id.btnSearch);
        btnLogout = findViewById(R.id.btnLogout);
        btnStopTracking = findViewById(R.id.btnStopTracking);
        fabRecenter = findViewById(R.id.fabRecenter);
        tvStatus = findViewById(R.id.tvStatus);
        tvConnectionStatus = findViewById(R.id.tvConnectionStatus);
        cvSearch = findViewById(R.id.cvSearch);
        cvTrackingInfo = findViewById(R.id.cvTrackingInfo);
        map = findViewById(R.id.map);

        createNotificationChannel();
        requestPermissions();

        if (map != null) {
            setupProfessionalMap();
        }

        // Monitor Firebase Connection
        DatabaseReference connectedRef = FirebaseDatabase.getInstance(FirebaseConfig.DATABASE_URL).getReference(".info/connected");
        connectedRef.addValueEventListener(new ValueEventListener() {
            @Override
            public void onDataChange(@NonNull DataSnapshot snapshot) {
                Boolean connected = snapshot.getValue(Boolean.class);
                if (connected != null && connected) {
                    tvConnectionStatus.setText("Connection: Online");
                    tvConnectionStatus.setTextColor(Color.parseColor("#4CAF50"));
                } else {
                    tvConnectionStatus.setText("Connection: Offline");
                    tvConnectionStatus.setTextColor(Color.parseColor("#F44336"));
                }
            }
            @Override
            public void onCancelled(@NonNull DatabaseError error) {}
        });

        btnSearch.setOnClickListener(v -> {
            String busNumber = etBusSearch.getText().toString().trim();
            if (!TextUtils.isEmpty(busNumber)) {
                trackBus(busNumber);
            } else {
                Toast.makeText(this, "Please enter a bus number", Toast.LENGTH_SHORT).show();
            }
        });

        btnStopTracking.setOnClickListener(v -> {
            stopTracking();
        });

        btnLogout.setOnClickListener(v -> {
            FirebaseAuth.getInstance().signOut();
            startActivity(new Intent(StudentDashboardActivity.this, LoginActivity.class));
            finish();
        });

        fabRecenter.setOnClickListener(v -> {
            if (currentBusPos != null) {
                map.getController().animateTo(currentBusPos, 18.0, 1000L);
            } else if (myLocationOverlay != null && myLocationOverlay.getMyLocation() != null) {
                map.getController().animateTo(myLocationOverlay.getMyLocation(), 17.0, 1000L);
            }
        });
    }

    private void stopTracking() {
        if (locationListener != null && currentTrackedBus != null) {
            mDatabase.child("locations").child(currentTrackedBus).removeEventListener(locationListener);
        }
        if (busMarker != null) {
            map.getOverlays().remove(busMarker);
            busMarker = null;
        }
        currentTrackedBus = null;
        currentBusPos = null;
        cvTrackingInfo.setVisibility(View.GONE);
        cvSearch.setVisibility(View.VISIBLE);
        map.invalidate();
    }

    private void setupProfessionalMap() {
        XYTileSource googleRoads = new XYTileSource(
                "GoogleRoads",
                1, 19, 256, ".png",
                new String[]{"https://mt1.google.com/vt/lyrs=m&x={x}&y={y}&z={z}"});
        map.setTileSource(googleRoads);

        map.setMultiTouchControls(true);
        map.setTilesScaledToDpi(true);
        map.setFlingEnabled(true);
        map.getController().setZoom(15.0);
        map.setMaxZoomLevel(19.0);
        map.setMinZoomLevel(3.0);

        CompassOverlay compassOverlay = new CompassOverlay(this, new InternalCompassOrientationProvider(this), map);
        compassOverlay.enableCompass();
        map.getOverlays().add(compassOverlay);

        ScaleBarOverlay scaleBarOverlay = new ScaleBarOverlay(map);
        scaleBarOverlay.setCentred(true);
        scaleBarOverlay.setScaleBarOffset(200, 10);
        map.getOverlays().add(scaleBarOverlay);

        myLocationOverlay = new MyLocationNewOverlay(new GpsMyLocationProvider(this), map);
        myLocationOverlay.enableMyLocation();

        myLocationOverlay.runOnFirstFix(() -> {
            runOnUiThread(() -> {
                if (currentBusPos != null) {
                    checkProximity(currentBusPos, lastKnownBusSpeed);
                }
            });
        });

        map.getOverlays().add(myLocationOverlay);
        addTrafficLayer();
    }

    private void addTrafficLayer() {
        OnlineTileSourceBase googleTrafficSource = new XYTileSource(
                "GoogleTraffic",
                1, 19, 256, "png",
                new String[]{"https://mt1.google.com/vt/lyrs=h,traffic&x=%d&y=%d&z=%d"}) {
            @Override
            public String getTileURLString(long pMapTileIndex) {
                return String.format(Locale.US, getBaseUrl(), 
                        MapTileIndex.getX(pMapTileIndex), 
                        MapTileIndex.getY(pMapTileIndex), 
                        MapTileIndex.getZoom(pMapTileIndex));
            }
        };

        MapTileProviderBasic provider = new MapTileProviderBasic(getApplicationContext(), googleTrafficSource);
        TilesOverlay trafficOverlay = new TilesOverlay(provider, getApplicationContext());
        trafficOverlay.setLoadingBackgroundColor(Color.TRANSPARENT);
        map.getOverlays().add(trafficOverlay);
    }

    private void trackBus(String busNumber) {
        if (locationListener != null && currentTrackedBus != null) {
            mDatabase.child("locations").child(currentTrackedBus).removeEventListener(locationListener);
        }
        
        currentTrackedBus = busNumber.toUpperCase().trim().replaceAll("\\s+", "");
        isFirstFix = true;
        proximityNotificationSent = false;

        cvSearch.setVisibility(View.GONE);
        cvTrackingInfo.setVisibility(View.VISIBLE);
        tvStatus.setText("Connecting to " + currentTrackedBus + "...");

        DatabaseReference busRef = FirebaseDatabase.getInstance(FirebaseConfig.DATABASE_URL)
                .getReference("locations").child(currentTrackedBus);

        locationListener = new ValueEventListener() {
            @Override
            public void onDataChange(@NonNull DataSnapshot snapshot) {
                if (snapshot.exists()) {
                    try {
                        Double lat = snapshot.child("latitude").getValue(Double.class);
                        Double lng = snapshot.child("longitude").getValue(Double.class);

                        Object speedObj = snapshot.child("speed").getValue();
                        float speed = 0.0f;
                        if (speedObj != null) speed = Float.parseFloat(speedObj.toString());
                        lastKnownBusSpeed = speed;

                        if (lat != null && lng != null) {
                            GeoPoint newPos = new GeoPoint(lat, lng);
                            updateMarkerSmoothly(newPos, currentTrackedBus);
                            checkProximity(newPos, speed);
                        }
                    } catch (Exception e) {
                        Log.e("BusTracker", "Error: " + e.getMessage());
                    }
                } else {
                    tvStatus.setText("Bus " + currentTrackedBus + " not found");
                    stopTracking();
                }
            }

            @Override
            public void onCancelled(@NonNull DatabaseError error) {}
        };
        busRef.addValueEventListener(locationListener);
    }

    private void updateMarkerSmoothly(final GeoPoint newPos, String title) {
        currentBusPos = newPos;
        runOnUiThread(() -> {
            if (busMarker == null) {
                busMarker = new Marker(map);
                busMarker.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER);
                busMarker.setFlat(true);
                Drawable d = ResourcesCompat.getDrawable(getResources(), R.drawable.college_bus, null);
                if (d != null) {
                    Bitmap b = Bitmap.createScaledBitmap(((BitmapDrawable) d).getBitmap(), 60, 60, true);
                    busMarker.setIcon(new BitmapDrawable(getResources(), b));
                }
                map.getOverlays().add(busMarker);
                busMarker.setPosition(newPos);
            } else {
                animateMarker(busMarker, newPos);
            }
            busMarker.setTitle("Bus: " + title);

            if (isFirstFix) {
                map.getController().animateTo(newPos, 18.0, 1500L);
                isFirstFix = false;
            }
            map.invalidate();
        });
    }

    private void animateMarker(final Marker marker, final GeoPoint toPosition) {
        if (markerAnimator != null) markerAnimator.cancel();

        final GeoPoint startPos = marker.getPosition();
        markerAnimator = ValueAnimator.ofObject((fraction, startValue, endValue) -> {
            double lat = ((GeoPoint) startValue).getLatitude() + (((GeoPoint) endValue).getLatitude() - ((GeoPoint) startValue).getLatitude()) * (float) fraction;
            double lon = ((GeoPoint) startValue).getLongitude() + (((GeoPoint) endValue).getLongitude() - ((GeoPoint) startValue).getLongitude()) * (float) fraction;
            return new GeoPoint(lat, lon);
        }, startPos, toPosition);

        markerAnimator.setDuration(1000); // 1 second animation for smoothness
        markerAnimator.setInterpolator(new LinearInterpolator());
        markerAnimator.addUpdateListener(animation -> {
            GeoPoint animatedPos = (GeoPoint) animation.getAnimatedValue();
            marker.setPosition(animatedPos);
            map.invalidate();
        });
        markerAnimator.start();
    }

    private void checkProximity(GeoPoint busPos, float busSpeed) {
        if (myLocationOverlay != null && myLocationOverlay.getMyLocation() != null) {
            GeoPoint studentPos = myLocationOverlay.getMyLocation();
            float[] results = new float[1];
            Location.distanceBetween(
                    studentPos.getLatitude(), studentPos.getLongitude(),
                    busPos.getLatitude(), busPos.getLongitude(),
                    results);

            float directDistance = results[0];
            float estimatedRoadDistance = directDistance * ROAD_DISTANCE_FACTOR;

            // Detect movement direction
            String directionInfo = "";
            if (lastDistance > 0) {
                if (directDistance > lastDistance + 2) { // Moving away
                    directionInfo = " (Moving Away)";
                }
            }
            lastDistance = directDistance;

            // Rolling average for speed to smooth ETA
            if (busSpeed > 0.5f) {
                if (speedSamples == 0) averageSpeed = busSpeed;
                else averageSpeed = (averageSpeed * 0.7f) + (busSpeed * 0.3f);
                speedSamples++;
            }

            // Use average speed or fallback if speed is too low
            float speedToUse = (averageSpeed > MIN_ACCURATE_SPEED) ? averageSpeed : DEFAULT_CITY_SPEED;

            // Adjust speed further based on traffic conditions (simple heuristic)
            String trafficStatus;
            if (busSpeed < 2.0f && busSpeed > 0.1f) {
                trafficStatus = "Heavy Traffic";
                speedToUse *= 0.7f; // Slow down ETA calculation
            } else if (busSpeed < 5.0f) {
                trafficStatus = "Moderate Traffic";
                speedToUse *= 0.9f;
            } else {
                trafficStatus = "Smooth Flow";
            }

            int etaSeconds = (int) (estimatedRoadDistance / speedToUse);
            int etaMinutes = (int) Math.ceil(etaSeconds / 60.0);

            String distStr = directDistance < 1000 ? (int) directDistance + "m" : String.format(Locale.getDefault(), "%.1f km", directDistance / 1000);
            String etaStr = etaMinutes <= 1 ? "1 min" : etaMinutes + " mins";

            if (!directionInfo.isEmpty()) {
                tvStatus.setText(String.format(Locale.getDefault(), "Distance: %s%s", distStr, directionInfo));
            } else {
                tvStatus.setText(String.format(Locale.getDefault(), "Distance: %s • ETA: %s", distStr, etaStr));
            }
            
            tvConnectionStatus.setText(String.format("Traffic: %s • Live", trafficStatus));
            tvConnectionStatus.setTextColor(busSpeed < 2.0f ? Color.RED : (busSpeed < 5.0f ? Color.parseColor("#FFA500") : Color.parseColor("#4CAF50")));

            if (directDistance < 500) {
                sendProximityNotification(distStr, etaStr, trafficStatus);
            } else {
                proximityNotificationSent = false;
                NotificationManager manager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
                if (manager != null) manager.cancel(100);
            }
        } else {
            tvStatus.setText("Locating your GPS...");
        }
    }

    private void sendProximityNotification(String distStr, String etaStr, String trafficStatus) {
        NotificationCompat.Builder builder = new NotificationCompat.Builder(this, "ProximityChannel")
                .setSmallIcon(R.drawable.college_bus)
                .setContentTitle("Bus Arriving Soon!")
                .setContentText(String.format("Dist: %s | Arrival: ~%s (%s)", distStr, etaStr, trafficStatus))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setOnlyAlertOnce(proximityNotificationSent)
                .setAutoCancel(true);

        NotificationManager manager = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager != null) {
            manager.notify(100, builder.build());
            proximityNotificationSent = true;
        }
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel channel = new NotificationChannel(
                    "ProximityChannel", "Bus Proximity Alerts", NotificationManager.IMPORTANCE_HIGH);
            NotificationManager manager = getSystemService(NotificationManager.class);
            if (manager != null) manager.createNotificationChannel(channel);
        }
    }

    private void requestPermissions() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            ActivityCompat.requestPermissions(this, new String[]{Manifest.permission.ACCESS_FINE_LOCATION}, 1);
        }
    }

    @Override public void onResume() { super.onResume(); if (map != null) map.onResume(); }
    @Override public void onPause() { super.onPause(); if (map != null) map.onPause(); }
    @Override protected void onDestroy() {
        super.onDestroy();
        if (markerAnimator != null) markerAnimator.cancel();
        if (locationListener != null && currentTrackedBus != null) {
            mDatabase.child("locations").child(currentTrackedBus).removeEventListener(locationListener);
        }
    }
}