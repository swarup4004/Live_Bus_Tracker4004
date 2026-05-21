package com.example.myapplication;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.location.Location;
import android.os.Build;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.util.Log;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.core.app.NotificationCompat;

import com.google.android.gms.location.FusedLocationProviderClient;
import com.google.android.gms.location.LocationCallback;
import com.google.android.gms.location.LocationRequest;
import com.google.android.gms.location.LocationResult;
import com.google.android.gms.location.LocationServices;
import com.google.android.gms.location.Priority;
import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.database.DataSnapshot;
import com.google.firebase.database.DatabaseError;
import com.google.firebase.database.DatabaseReference;
import com.google.firebase.database.FirebaseDatabase;
import com.google.firebase.database.ServerValue;
import com.google.firebase.database.ValueEventListener;
import androidx.annotation.NonNull;

import java.util.Calendar;
import java.util.HashMap;
import java.util.Map;

public class LocationService extends Service {

    private FusedLocationProviderClient fusedLocationClient;
    private LocationCallback locationCallback;
    private DatabaseReference mDatabase;
    private String driverId;
    private String busNumber;
    private PowerManager.WakeLock wakeLock;
    private int updateCount = 0;

    @Override
    public void onCreate() {
        super.onCreate();
        fusedLocationClient = LocationServices.getFusedLocationProviderClient(this);
        mDatabase = FirebaseDatabase.getInstance(FirebaseConfig.DATABASE_URL).getReference();

        if (FirebaseAuth.getInstance().getCurrentUser() != null) {
            driverId = FirebaseAuth.getInstance().getCurrentUser().getUid();
        }

        PowerManager powerManager = (PowerManager) getSystemService(POWER_SERVICE);
        wakeLock = powerManager.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BusTracker:LocationWakeLock");
        wakeLock.acquire(6 * 60 * 60 * 1000L);

        monitorConnection();
    }

    private void monitorConnection() {
        mDatabase.child(".info/connected").addValueEventListener(new ValueEventListener() {
            @Override
            public void onDataChange(@NonNull DataSnapshot snapshot) {
                boolean connected = snapshot.getValue(Boolean.class) != null && snapshot.getValue(Boolean.class);
                if (!connected) {
                    updateNotification("Waiting for Internet Connection...");
                } else if (busNumber != null) {
                    updateNotification("Tracking Bus: " + busNumber + " (Connected)");
                }
            }
            @Override
            public void onCancelled(@NonNull DatabaseError error) {}
        });
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && intent.hasExtra("busNumber")) {
            busNumber = intent.getStringExtra("busNumber");
        }

        createNotificationChannel();
        Notification notification = buildNotification("Initializing tracking...");

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION);
        } else {
            startForeground(1, notification);
        }

        if (busNumber != null) {
            handleStartTracking();
        } else if (FirebaseAuth.getInstance().getCurrentUser() != null) {
            fetchBusNumberAndStart();
        }

        return START_REDELIVER_INTENT;
    }

    private void fetchBusNumberAndStart() {
        String uid = FirebaseAuth.getInstance().getCurrentUser().getUid();
        FirebaseDatabase.getInstance(FirebaseConfig.DATABASE_URL).getReference("users")
                .child(uid).child("busNumber").get().addOnSuccessListener(snapshot -> {
                    if (snapshot.exists()) {
                        busNumber = snapshot.getValue(String.class);
                        handleStartTracking();
                    }
                });
    }

    private void handleStartTracking() {
        if (busNumber != null) {
            busNumber = busNumber.toUpperCase().trim().replaceAll("\\s+", "");
            updateNotification("Tracking Bus: " + busNumber);
            startLocationUpdates();
        }
    }

    private Notification buildNotification(String text) {
        return new NotificationCompat.Builder(this, "LocationChannel")
                .setContentTitle("Bus Tracking Active")
                .setContentText(text)
                .setSmallIcon(R.drawable.college_logo)
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setOngoing(true)
                .build();
    }

    private void updateNotification(String text) {
        Notification notification = buildNotification(text);
        NotificationManager manager = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        manager.notify(1, notification);
    }

    private void startLocationUpdates() {
        // High precision settings for real-time tracking
        LocationRequest locationRequest = new LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 1000)
                .setWaitForAccurateLocation(true)
                .setMinUpdateIntervalMillis(500)
                .setMaxUpdateDelayMillis(1000)
                .setMinUpdateDistanceMeters(0)
                .build();

        Toast.makeText(this, "Acquiring Precise GPS Signal...", Toast.LENGTH_LONG).show();

        locationCallback = new LocationCallback() {
            @Override
            public void onLocationResult(LocationResult locationResult) {
                if (locationResult == null) return;

                Location location = locationResult.getLastLocation();
                if (location != null) {
                    updateLocationInFirebase(location);
                }
            }
        };

        try {
            fusedLocationClient.requestLocationUpdates(locationRequest, locationCallback, Looper.getMainLooper());
        } catch (SecurityException e) {
            e.printStackTrace();
        }
    }

    private void updateLocationInFirebase(Location location) {
        if (busNumber == null) return;

        Map<String, Object> updates = new HashMap<>();
        updates.put("latitude", location.getLatitude());
        updates.put("longitude", location.getLongitude());
        updates.put("bearing", location.getBearing());
        updates.put("speed", location.getSpeed());
        updates.put("accuracy", location.getAccuracy());
        updates.put("timestamp", System.currentTimeMillis());
        updates.put("lastUpdated", ServerValue.TIMESTAMP);

        Log.d("BusTracker", "Updating location for " + busNumber + ": " + location.getLatitude() + ", " + location.getLongitude());

        mDatabase.child("locations").child(busNumber).updateChildren(updates)
                .addOnSuccessListener(aVoid -> {
                    updateCount++;
                    Log.d("BusTracker", "Firebase update success (" + updateCount + ")");
                    updateNotification("Tracking Active: " + busNumber + " (" + updateCount + ")");
                })
                .addOnFailureListener(e -> {
                    Log.e("BusTracker", "Firebase update failed: " + e.getMessage());
                    updateNotification("Sync Error: " + e.getMessage());
                });
    }

    private void createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationChannel serviceChannel = new NotificationChannel(
                    "LocationChannel",
                    "Location Service Channel",
                    NotificationManager.IMPORTANCE_DEFAULT
            );
            NotificationManager manager = getSystemService(NotificationManager.class);
            manager.createNotificationChannel(serviceChannel);
        }
    }

    @Nullable
    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        if (fusedLocationClient != null && locationCallback != null) {
            fusedLocationClient.removeLocationUpdates(locationCallback);
        }
        if (wakeLock != null && wakeLock.isHeld()) {
            wakeLock.release();
        }
    }
}