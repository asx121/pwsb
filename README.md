# PWSB - Public Warning System Bharat (v3.0 — Mobile + Google TV / Android TV + Statewide & Cross-Border Console)

Complete All-in-One Disaster Alert Network (`PWSB`) for **Android Mobile**, **Google TV / Android TV**, **24/7 Render Backend (`server.py`)**, **Zero-CORS Web Admin Panel**, and **GitHub Actions Auto APK Builder**.

## Folder Structure
- `android-app/` — Universal Kotlin App for **Android Phones + Google TV & Android TV** (`LEANBACK_LAUNCHER` + D-Pad TV Remote UI + Mobile Dashboard)
- `admin-panel/` — Web Admin Console + Python Backend (`server.py`) with **Statewide (All Cities) + City-Wise Alerts**, **Interactive Map Click / Search**, and **Cross-State / Cross-Border Earthquake Epicenter Targeting**
- `.github/workflows/build-apk.yml` — Automatic GitHub Actions APK Compiler

## Step 1: GitHub se APK Kaise Banayein (Bina Android Studio)
1. GitHub par ek naya repository banayein aur is ZIP ki saari files aur folders (`.github`, `android-app`, `admin-panel`, `README.md`) upload/push kar dein.
2. Repo ke **Actions** tab me jayein -> **Build PWSB Android & TV APK** -> **Run workflow** (ya `main` branch par push karte hi automatic chal jayega).
3. ~2-3 minute me **Artifacts** se `PWSB-Mobile-and-TV-APK` (`PWSB-Mobile-and-TV-Universal.apk`) download karke Android Phone, Google TV, ya Android TV me install kar lein.

## Step 2: Admin Panel & Render Deployment
- Render par `admin-panel` root directory aur `python3 server.py` start command ke saath deploy karein.
- Environment Variables set karein: `ONESIGNAL_APP_ID`, `ONESIGNAL_REST_API_KEY`, `ADMIN_USERNAME`, `ADMIN_PASSWORD` (aur optional `IMD_API_KEY`).

## What's New in v3.1
- **Live Real-Time Clock**: Added live 1-second digital clock (time + date + timezone) on the **PWSB Mobile App Dashboard**, **Google TV / Android TV Dashboard**, and **Web Admin Panel** topbar.
- **USGS Earthquake 1-Day (24h) Auto-Clean on App**: Recent earthquakes stay visible on the **App Live Map**, **Live Alerts Feed**, **Dashboard Live Alert Banner**, **Earthquake Tab**, and **TV Dashboard** for **1 day (24 hours)** only, then automatically delete themselves.
- **Strict IMD API Auto-Sync & Auto-Clear**: IMD weather alerts appear automatically when issued by IMD and automatically clear from Mobile & TV banners, feed, and map as soon as IMD removes them.
- **Permanent Past & Present Alert History in Admin Panel**: Every Earthquake (USGS), IMD Weather Alert, and Admin Alert is stored permanently in `admin-panel/data/alert_history.json` (`/api/alert-history`) with **Present (Live)** and **Past (Archived)** filters — clearing or revoking an alert from the App never deletes its record from the Admin Panel.
