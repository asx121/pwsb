#!/usr/bin/env python3
"""
PWSB - Public Warning System Bharat Server (v3.0 — Statewide, City-Wise, Cross-Border & TV Edition)
- Serves Admin Panel static files
- Zero-CORS OneSignal Push Proxy (/api/onesignal)
- Live IMD Weather Warnings & Forecast API (/api/imd-alerts, /api/imd-status, /api/imd/sync-now, /api/imd/city-forecast)
- Live India + Cross-Border Regional Earthquakes Proxy (/api/earthquakes) for NCS / USGS feed
- India States & Cities Directory (/api/locations) for Statewide (All Cities) + City-Wise Targeting
- Live Active Alerts & Remote Revoke Store (/api/active-alerts, /api/active-alerts/revoke)
- 24/7 Background IMD Weather Auto-Watcher
"""

import hashlib
import html
import json
import os
import re
import threading
import time
import urllib.error
import urllib.parse
import urllib.request
import xml.etree.ElementTree as ET
from datetime import datetime
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer

BASE_DIR = os.path.dirname(os.path.abspath(__file__))
DATA_DIR = os.path.join(BASE_DIR, "data")
os.makedirs(DATA_DIR, exist_ok=True)

ACTIVE_FILE = os.path.join(DATA_DIR, "active_alerts.json")
AUTH_FILE = os.path.join(DATA_DIR, "admin_auth.json")
CFG_FILE = os.path.join(DATA_DIR, "onesignal_config.json")
SEEN_FILE = os.path.join(DATA_DIR, "seen_imd.json")
SEEN_QUAKES_FILE = os.path.join(DATA_DIR, "seen_quakes.json")
PARSED_FILE = os.path.join(DATA_DIR, "imd_parsed.json")
HISTORY_FILE = os.path.join(DATA_DIR, "alert_history.json")
SCHEDULED_FILE = os.path.join(DATA_DIR, "scheduled_alerts.json")
ONE_DAY_MS = 24 * 60 * 60 * 1000

IMD_CAP_RSS_URL = os.environ.get(
    "IMD_CAP_RSS_URL",
    "https://cap-sources.s3.amazonaws.com/in-imd-en/rss.xml"
).strip()
IMD_API_BASE_URL = os.environ.get("IMD_API_BASE_URL", "https://api.imd.gov.in/api/v1").rstrip("/")
IMD_API_KEY = os.environ.get("IMD_API_KEY", "").strip()

# South Asia bounding box covering India + cross-border Nepal, Afghanistan, Tibet, Myanmar, Pakistan
USGS_URL = (
    "https://earthquake.usgs.gov/fdsnws/event/1/query?format=geojson"
    "&limit=75&minlatitude=5.0&maxlatitude=38.5&minlongitude=65.0&maxlongitude=99.5"
)

LOCK = threading.Lock()
ETAG_CACHE = {}
STATUS = {
    "watcher_active": True,
    "auto_push_enabled": True,
    "last_checked": "Starting...",
    "feed_count": 0,
    "map_zones": 0,
    "auto_pushed": 0,
    "imd_api_configured": bool(IMD_API_KEY),
    "error": ""
}

QUAKE_STATUS = {
    "watcher_active": True,
    "auto_push_enabled": True,
    "last_checked": "Starting...",
    "feed_count": 0,
    "auto_pushed": 0,
    "last_event": "",
    "error": ""
}

INDIA_STATE_CITIES = {
    "Uttar Pradesh": {
        "lat": 26.8467,
        "lon": 80.9462,
        "radius_km": 360,
        "cities": [
            "Agra",
            "Aligarh",
            "Ambedkar Nagar",
            "Amethi",
            "Amroha",
            "Auraiya",
            "Ayodhya",
            "Azamgarh",
            "Baghpat",
            "Bahraich",
            "Ballia",
            "Balrampur",
            "Banda",
            "Barabanki",
            "Bareilly",
            "Basti",
            "Bhadohi",
            "Bijnor",
            "Budaun",
            "Bulandshahr",
            "Chandauli",
            "Chitrakoot",
            "Deoria",
            "Etah",
            "Etawah",
            "Farrukhabad",
            "Fatehpur",
            "Firozabad",
            "Gautam Buddha Nagar",
            "Noida",
            "Greater Noida",
            "Ghaziabad",
            "Ghazipur",
            "Gonda",
            "Gorakhpur",
            "Hamirpur",
            "Hapur",
            "Hardoi",
            "Hathras",
            "Jalaun",
            "Jaunpur",
            "Jhansi",
            "Kannauj",
            "Kanpur Dehat",
            "Kanpur Nagar",
            "Kanpur",
            "Kasganj",
            "Kaushambi",
            "Kheri",
            "Lakhimpur Kheri",
            "Kushinagar",
            "Lalitpur",
            "Lucknow",
            "Maharajganj",
            "Mahoba",
            "Mainpuri",
            "Mathura",
            "Mau",
            "Meerut",
            "Mirzapur",
            "Moradabad",
            "Muzaffarnagar",
            "Pilibhit",
            "Pratapgarh",
            "Prayagraj",
            "Raebareli",
            "Rampur",
            "Saharanpur",
            "Sambhal",
            "Sant Kabir Nagar",
            "Shahjahanpur",
            "Shamli",
            "Shravasti",
            "Siddharthnagar",
            "Sitapur",
            "Sonbhadra",
            "Sultanpur",
            "Unnao",
            "Varanasi"
        ]
    },
    "Bihar": {
        "lat": 25.0961,
        "lon": 85.3131,
        "radius_km": 240,
        "cities": [
            "Araria",
            "Arwal",
            "Aurangabad",
            "Banka",
            "Begusarai",
            "Bhagalpur",
            "Bhojpur",
            "Ara",
            "Buxar",
            "Darbhanga",
            "East Champaran",
            "Motihari",
            "Gaya",
            "Gopalganj",
            "Jamui",
            "Jehanabad",
            "Kaimur",
            "Bhabua",
            "Katihar",
            "Khagaria",
            "Kishanganj",
            "Lakhisarai",
            "Madhepura",
            "Madhubani",
            "Munger",
            "Muzaffarpur",
            "Nalanda",
            "Bihar Sharif",
            "Nawada",
            "Patna",
            "Purnia",
            "Rohtas",
            "Sasaram",
            "Saharsa",
            "Samastipur",
            "Saran",
            "Chhapra",
            "Sheikhpura",
            "Sheohar",
            "Sitamarhi",
            "Siwan",
            "Supaul",
            "Vaishali",
            "Hajipur",
            "West Champaran",
            "Bettiah"
        ]
    },
    "Maharashtra": {
        "lat": 19.7515,
        "lon": 75.7139,
        "radius_km": 380,
        "cities": [
            "Ahmednagar",
            "Ahilyanagar",
            "Akola",
            "Amravati",
            "Aurangabad",
            "Chhatrapati Sambhajinagar",
            "Beed",
            "Bhandara",
            "Buldhana",
            "Chandrapur",
            "Dhule",
            "Gadchiroli",
            "Gondia",
            "Hingoli",
            "Jalgaon",
            "Jalna",
            "Kolhapur",
            "Latur",
            "Mumbai City",
            "Mumbai Suburban",
            "Mumbai",
            "Navi Mumbai",
            "Nagpur",
            "Nanded",
            "Nandurbar",
            "Nashik",
            "Osmanabad",
            "Dharashiv",
            "Palghar",
            "Vasai-Virar",
            "Parbhani",
            "Pune",
            "Pimpri-Chinchwad",
            "Raigad",
            "Alibag",
            "Panvel",
            "Ratnagiri",
            "Sangli",
            "Satara",
            "Sindhudurg",
            "Solapur",
            "Thane",
            "Kalyan-Dombivli",
            "Ulhasnagar",
            "Wardha",
            "Washim",
            "Yavatmal"
        ]
    },
    "Madhya Pradesh": {
        "lat": 22.9734,
        "lon": 78.6569,
        "radius_km": 360,
        "cities": [
            "Agar Malwa",
            "Alirajpur",
            "Anuppur",
            "Ashoknagar",
            "Balaghat",
            "Barwani",
            "Betul",
            "Bhind",
            "Bhopal",
            "Burhanpur",
            "Chhatarpur",
            "Chhindwara",
            "Damoh",
            "Datia",
            "Dewas",
            "Dhar",
            "Dindori",
            "Guna",
            "Gwalior",
            "Harda",
            "Hoshangabad",
            "Narmadapuram",
            "Indore",
            "Jabalpur",
            "Jhabua",
            "Katni",
            "Khandwa",
            "Khargone",
            "Maihar",
            "Mandla",
            "Mandsaur",
            "Mauganj",
            "Morena",
            "Narsinghpur",
            "Neemuch",
            "Niwari",
            "Pandhurna",
            "Panna",
            "Raisen",
            "Rajgarh",
            "Ratlam",
            "Rewa",
            "Sagar",
            "Satna",
            "Sehore",
            "Seoni",
            "Shahdol",
            "Shajapur",
            "Sheopur",
            "Shivpuri",
            "Sidhi",
            "Singrauli",
            "Tikamgarh",
            "Ujjain",
            "Umaria",
            "Vidisha"
        ]
    },
    "Rajasthan": {
        "lat": 27.0238,
        "lon": 74.2179,
        "radius_km": 400,
        "cities": [
            "Ajmer",
            "Alwar",
            "Anupgarh",
            "Balotra",
            "Banswara",
            "Baran",
            "Barmer",
            "Beawar",
            "Bharatpur",
            "Bhilwara",
            "Bikaner",
            "Bundi",
            "Chittorgarh",
            "Churu",
            "Dausa",
            "Deeg",
            "Dholpur",
            "Didwana-Kuchaman",
            "Dudu",
            "Dungarpur",
            "Gangapur City",
            "Hanumangarh",
            "Jaipur",
            "Jaipur Rural",
            "Jaisalmer",
            "Jalore",
            "Jhalawar",
            "Jhunjhunu",
            "Jodhpur",
            "Jodhpur Rural",
            "Karauli",
            "Kekri",
            "Khairthal-Tijara",
            "Kota",
            "Kotputli-Behror",
            "Nagaur",
            "Neem Ka Thana",
            "Pali",
            "Phalodi",
            "Pratapgarh",
            "Rajsamand",
            "Salumbar",
            "Sanchore",
            "Sawai Madhopur",
            "Shahpura",
            "Sikar",
            "Sirohi",
            "Sri Ganganagar",
            "Tonk",
            "Udaipur"
        ]
    },
    "Gujarat": {
        "lat": 22.2587,
        "lon": 71.1924,
        "radius_km": 300,
        "cities": [
            "Ahmedabad",
            "Amreli",
            "Anand",
            "Aravalli",
            "Banaskantha",
            "Palanpur",
            "Bharuch",
            "Bhavnagar",
            "Botad",
            "Chhota Udaipur",
            "Dahod",
            "Dang",
            "Devbhoomi Dwarka",
            "Dwarka",
            "Gandhinagar",
            "Gir Somnath",
            "Veraval",
            "Jamnagar",
            "Junagadh",
            "Kheda",
            "Nadiad",
            "Kutch",
            "Bhuj",
            "Mahisagar",
            "Mehsana",
            "Morbi",
            "Narmada",
            "Navsari",
            "Panchmahal",
            "Godhra",
            "Patan",
            "Porbandar",
            "Rajkot",
            "Sabarkantha",
            "Himmatnagar",
            "Surat",
            "Surendranagar",
            "Tapi",
            "Vyara",
            "Vadodara",
            "Valsad",
            "Vapi"
        ]
    },
    "West Bengal": {
        "lat": 22.9868,
        "lon": 87.855,
        "radius_km": 280,
        "cities": [
            "Alipurduar",
            "Bankura",
            "Birbhum",
            "Suri",
            "Cooch Behar",
            "Dakshin Dinajpur",
            "Balurghat",
            "Darjeeling",
            "Siliguri",
            "Hooghly",
            "Chinsurah",
            "Howrah",
            "Jalpaiguri",
            "Jhargram",
            "Kalimpong",
            "Kolkata",
            "Malda",
            "Murshidabad",
            "Baharampur",
            "Nadia",
            "Krishnanagar",
            "North 24 Parganas",
            "Barasat",
            "Bidhannagar",
            "Paschim Bardhaman",
            "Asansol",
            "Durgapur",
            "Paschim Medinipur",
            "Kharagpur",
            "Midnapore",
            "Purba Bardhaman",
            "Bardhaman",
            "Purba Medinipur",
            "Tamluk",
            "Haldia",
            "Purulia",
            "South 24 Parganas",
            "Baruipur",
            "Uttar Dinajpur",
            "Raiganj"
        ]
    },
    "Tamil Nadu": {
        "lat": 11.1271,
        "lon": 78.6569,
        "radius_km": 300,
        "cities": [
            "Ariyalur",
            "Chengalpattu",
            "Chennai",
            "Coimbatore",
            "Cuddalore",
            "Dharmapuri",
            "Dindigul",
            "Erode",
            "Kallakurichi",
            "Kanchipuram",
            "Kanyakumari",
            "Nagercoil",
            "Karur",
            "Krishnagiri",
            "Hosur",
            "Madurai",
            "Mayiladuthurai",
            "Nagapattinam",
            "Namakkal",
            "Nilgiris",
            "Ooty",
            "Perambalur",
            "Pudukkottai",
            "Ramanathapuram",
            "Ranipet",
            "Salem",
            "Sivaganga",
            "Tenkasi",
            "Thanjavur",
            "Theni",
            "Thoothukudi",
            "Tiruchirappalli",
            "Tirunelveli",
            "Tirupathur",
            "Tiruppur",
            "Tiruvallur",
            "Tiruvannamalai",
            "Tiruvarur",
            "Vellore",
            "Viluppuram",
            "Virudhunagar"
        ]
    },
    "Karnataka": {
        "lat": 15.3173,
        "lon": 75.7139,
        "radius_km": 310,
        "cities": [
            "Bagalkot",
            "Ballari",
            "Belagavi",
            "Bengaluru Rural",
            "Bengaluru Urban",
            "Bengaluru",
            "Bidar",
            "Chamarajanagar",
            "Chikkaballapur",
            "Chikkamagaluru",
            "Chitradurga",
            "Dakshina Kannada",
            "Mangaluru",
            "Davanagere",
            "Dharwad",
            "Hubballi",
            "Gadag",
            "Hassan",
            "Haveri",
            "Kalaburagi",
            "Kodagu",
            "Madikeri",
            "Kolar",
            "Koppal",
            "Mandya",
            "Mysuru",
            "Raichur",
            "Ramanagara",
            "Shivamogga",
            "Tumakuru",
            "Udupi",
            "Uttara Kannada",
            "Karwar",
            "Vijayanagara",
            "Vijayapura",
            "Yadgir"
        ]
    },
    "Telangana": {
        "lat": 18.1124,
        "lon": 79.0193,
        "radius_km": 230,
        "cities": [
            "Adilabad",
            "Bhadradri Kothagudem",
            "Hanumakonda",
            "Hyderabad",
            "Jagtial",
            "Jangaon",
            "Jayashankar Bhupalpally",
            "Jogulamba Gadwal",
            "Kamareddy",
            "Karimnagar",
            "Khammam",
            "Kumuram Bheem Asifabad",
            "Mahabubabad",
            "Mahabubnagar",
            "Mancherial",
            "Medak",
            "Medchal-Malkajgiri",
            "Mulugu",
            "Nagarkurnool",
            "Nalgonda",
            "Narayanpet",
            "Nirmal",
            "Nizamabad",
            "Peddapalli",
            "Rajanna Sircilla",
            "Rangareddy",
            "Sangareddy",
            "Siddipet",
            "Suryapet",
            "Vikarabad",
            "Wanaparthy",
            "Warangal",
            "Yadadri Bhuvanagiri"
        ]
    },
    "Andhra Pradesh": {
        "lat": 15.9129,
        "lon": 79.74,
        "radius_km": 300,
        "cities": [
            "Alluri Sitharama Raju",
            "Anakapalli",
            "Anantapur",
            "Annamayya",
            "Bapatla",
            "Chittoor",
            "Dr. B.R. Ambedkar Konaseema",
            "East Godavari",
            "Rajahmundry",
            "Eluru",
            "Guntur",
            "Kakinada",
            "Krishna",
            "Machilipatnam",
            "Kurnool",
            "Nandyal",
            "Nellore",
            "NTR",
            "Vijayawada",
            "Palnadu",
            "Parvathipuram Manyam",
            "Prakasam",
            "Ongole",
            "Sri Sathya Sai",
            "Srikakulam",
            "Tirupati",
            "Visakhapatnam",
            "Vizianagaram",
            "West Godavari",
            "Bhimavaram",
            "YSR Kadapa",
            "Kadapa"
        ]
    },
    "Odisha": {
        "lat": 20.9517,
        "lon": 85.0985,
        "radius_km": 260,
        "cities": [
            "Angul",
            "Balangir",
            "Balasore",
            "Bargarh",
            "Bhadrak",
            "Boudh",
            "Cuttack",
            "Deogarh",
            "Dhenkanal",
            "Gajapati",
            "Ganjam",
            "Berhampur",
            "Jagatsinghpur",
            "Paradip",
            "Jajpur",
            "Jharsuguda",
            "Kalahandi",
            "Bhawanipatna",
            "Kandhamal",
            "Phulbani",
            "Kendrapara",
            "Kendujhar",
            "Khordha",
            "Bhubaneswar",
            "Koraput",
            "Malkangiri",
            "Mayurbhanj",
            "Baripada",
            "Nabarangpur",
            "Nayagarh",
            "Nuapada",
            "Puri",
            "Rayagada",
            "Sambalpur",
            "Subarnapur",
            "Sundargarh",
            "Rourkela"
        ]
    },
    "Assam": {
        "lat": 26.2006,
        "lon": 92.9376,
        "radius_km": 260,
        "cities": [
            "Bajali",
            "Baksa",
            "Barpeta",
            "Biswanath",
            "Bongaigaon",
            "Cachar",
            "Silchar",
            "Charaideo",
            "Chirang",
            "Darrang",
            "Mangaldoi",
            "Dhemaji",
            "Dhubri",
            "Dibrugarh",
            "Dima Hasao",
            "Haflong",
            "Goalpara",
            "Golaghat",
            "Hailakandi",
            "Hojai",
            "Jorhat",
            "Kamrup",
            "Kamrup Metropolitan",
            "Guwahati",
            "Karbi Anglong",
            "Diphu",
            "Karimganj",
            "Kokrajhar",
            "Lakhimpur",
            "Majuli",
            "Morigaon",
            "Nagaon",
            "Nalbari",
            "Sivasagar",
            "Sonitpur",
            "Tezpur",
            "South Salmara-Mankachar",
            "Tamulpur",
            "Tinsukia",
            "Udalguri",
            "West Karbi Anglong"
        ]
    },
    "Jharkhand": {
        "lat": 23.6102,
        "lon": 85.2799,
        "radius_km": 220,
        "cities": [
            "Bokaro",
            "Chatra",
            "Deoghar",
            "Dhanbad",
            "Dumka",
            "East Singhbhum",
            "Jamshedpur",
            "Garhwa",
            "Giridih",
            "Godda",
            "Gumla",
            "Hazaribagh",
            "Jamtara",
            "Khunti",
            "Koderma",
            "Latehar",
            "Lohardaga",
            "Pakur",
            "Palamu",
            "Medininagar",
            "Ramgarh",
            "Ranchi",
            "Sahebganj",
            "Seraikela Kharsawan",
            "Simdega",
            "West Singhbhum",
            "Chaibasa"
        ]
    },
    "Chhattisgarh": {
        "lat": 21.2787,
        "lon": 81.8661,
        "radius_km": 260,
        "cities": [
            "Balod",
            "Baloda Bazar",
            "Balrampur",
            "Bastar",
            "Jagdalpur",
            "Bemetara",
            "Bijapur",
            "Bilaspur",
            "Dantewada",
            "Dhamtari",
            "Durg",
            "Bhilai",
            "Gariaband",
            "Gaurela-Pendra-Marwahi",
            "Janjgir-Champa",
            "Jashpur",
            "Kabirdham",
            "Kawardha",
            "Kanker",
            "Khairagarh-Chhuikhadan-Gandai",
            "Kondagaon",
            "Korba",
            "Korea",
            "Mahasamund",
            "Manendragarh-Chirmiri-Bharatpur",
            "Mohla-Manpur-Ambagarh Chowki",
            "Mungeli",
            "Narayanpur",
            "Raigarh",
            "Raipur",
            "Rajnandgaon",
            "Sakti",
            "Sarangarh-Bilaigarh",
            "Sukma",
            "Surajpur",
            "Surguja",
            "Ambikapur"
        ]
    },
    "Punjab": {
        "lat": 31.1471,
        "lon": 75.3412,
        "radius_km": 190,
        "cities": [
            "Amritsar",
            "Barnala",
            "Bathinda",
            "Faridkot",
            "Fatehgarh Sahib",
            "Fazilka",
            "Ferozepur",
            "Gurdaspur",
            "Hoshiarpur",
            "Jalandhar",
            "Kapurthala",
            "Ludhiana",
            "Malerkotla",
            "Mansa",
            "Moga",
            "Pathankot",
            "Patiala",
            "Rupnagar",
            "Sahibzada Ajit Singh Nagar",
            "Mohali",
            "Sangrur",
            "Shaheed Bhagat Singh Nagar",
            "Nawanshahr",
            "Sri Muktsar Sahib",
            "Tarn Taran"
        ]
    },
    "Haryana": {
        "lat": 29.0588,
        "lon": 76.0856,
        "radius_km": 180,
        "cities": [
            "Ambala",
            "Bhiwani",
            "Charkhi Dadri",
            "Faridabad",
            "Fatehabad",
            "Gurugram",
            "Hisar",
            "Jhajjar",
            "Jind",
            "Kaithal",
            "Karnal",
            "Kurukshetra",
            "Mahendragarh",
            "Narnaul",
            "Nuh",
            "Palwal",
            "Panchkula",
            "Panipat",
            "Rewari",
            "Rohtak",
            "Sirsa",
            "Sonipat",
            "Yamunanagar"
        ]
    },
    "Kerala": {
        "lat": 10.8505,
        "lon": 76.2711,
        "radius_km": 210,
        "cities": [
            "Alappuzha",
            "Ernakulam",
            "Kochi",
            "Idukki",
            "Kannur",
            "Kasaragod",
            "Kollam",
            "Kottayam",
            "Kozhikode",
            "Malappuram",
            "Palakkad",
            "Pathanamthitta",
            "Thiruvananthapuram",
            "Thrissur",
            "Wayanad"
        ]
    },
    "Uttarakhand": {
        "lat": 30.0668,
        "lon": 79.0193,
        "radius_km": 180,
        "cities": [
            "Almora",
            "Bageshwar",
            "Chamoli",
            "Joshimath",
            "Champawat",
            "Dehradun",
            "Rishikesh",
            "Mussoorie",
            "Haridwar",
            "Roorkee",
            "Nainital",
            "Haldwani",
            "Pauri Garhwal",
            "Pithoragarh",
            "Rudraprayag",
            "Tehri Garhwal",
            "Udham Singh Nagar",
            "Rudrapur",
            "Kashipur",
            "Uttarkashi"
        ]
    },
    "Himachal Pradesh": {
        "lat": 31.1048,
        "lon": 77.1734,
        "radius_km": 170,
        "cities": [
            "Bilaspur",
            "Chamba",
            "Dalhousie",
            "Hamirpur",
            "Kangra",
            "Dharamshala",
            "Palampur",
            "Kinnaur",
            "Kullu",
            "Manali",
            "Lahaul and Spiti",
            "Keylong",
            "Mandi",
            "Shimla",
            "Sirmaur",
            "Nahan",
            "Solan",
            "Baddi",
            "Una"
        ]
    },
    "Jammu and Kashmir": {
        "lat": 33.7782,
        "lon": 76.5762,
        "radius_km": 200,
        "cities": [
            "Anantnag",
            "Pahalgam",
            "Bandipora",
            "Baramulla",
            "Gulmarg",
            "Sopore",
            "Budgam",
            "Doda",
            "Ganderbal",
            "Jammu",
            "Kathua",
            "Kishtwar",
            "Kulgam",
            "Kupwara",
            "Poonch",
            "Pulwama",
            "Rajouri",
            "Ramban",
            "Reasi",
            "Katra",
            "Samba",
            "Shopian",
            "Srinagar",
            "Udhampur"
        ]
    },
    "Delhi": {
        "lat": 28.6139,
        "lon": 77.209,
        "radius_km": 45,
        "cities": [
            "Central Delhi",
            "East Delhi",
            "New Delhi",
            "Delhi",
            "North Delhi",
            "North East Delhi",
            "North West Delhi",
            "Rohini",
            "Shahdara",
            "South Delhi",
            "Saket",
            "South East Delhi",
            "South West Delhi",
            "Dwarka",
            "West Delhi",
            "Karol Bagh",
            "Narela"
        ]
    },
    "Arunachal Pradesh": {
        "lat": 28.218,
        "lon": 94.7278,
        "radius_km": 240,
        "cities": [
            "Anjaw",
            "Bichom",
            "Changlang",
            "Dibang Valley",
            "East Kameng",
            "East Siang",
            "Pasighat",
            "Itanagar",
            "Kamle",
            "Keyi Panyor",
            "Kra Daadi",
            "Kurung Kumey",
            "Lepa Rada",
            "Lohit",
            "Tezu",
            "Longding",
            "Lower Dibang Valley",
            "Roing",
            "Lower Siang",
            "Lower Subansiri",
            "Ziro",
            "Namsai",
            "Pakke-Kessang",
            "Papum Pare",
            "Yupia",
            "Shi Yomi",
            "Siang",
            "Tawang",
            "Tirap",
            "Upper Siang",
            "Upper Subansiri",
            "West Kameng",
            "Bomdila",
            "West Siang",
            "Aalo"
        ]
    },
    "Manipur": {
        "lat": 24.6637,
        "lon": 93.9063,
        "radius_km": 120,
        "cities": [
            "Bishnupur",
            "Chandel",
            "Churachandpur",
            "Imphal East",
            "Imphal West",
            "Imphal",
            "Jiribam",
            "Kakching",
            "Kamjong",
            "Kangpokpi",
            "Noney",
            "Pherzawl",
            "Senapati",
            "Tamenglong",
            "Tengnoupal",
            "Thoubal",
            "Ukhrul"
        ]
    },
    "Meghalaya": {
        "lat": 25.467,
        "lon": 91.3662,
        "radius_km": 130,
        "cities": [
            "East Garo Hills",
            "Williamnagar",
            "East Jaintia Hills",
            "Khliehriat",
            "East Khasi Hills",
            "Shillong",
            "Cherrapunji",
            "Eastern West Khasi Hills",
            "North Garo Hills",
            "Resubelpara",
            "Ri-Bhoi",
            "Nongpoh",
            "South Garo Hills",
            "Baghmara",
            "South West Garo Hills",
            "Ampati",
            "South West Khasi Hills",
            "Mawkyrwat",
            "West Garo Hills",
            "Tura",
            "West Jaintia Hills",
            "Jowai",
            "West Khasi Hills",
            "Nongstoin"
        ]
    },
    "Mizoram": {
        "lat": 23.1645,
        "lon": 92.9376,
        "radius_km": 120,
        "cities": [
            "Aizawl",
            "Champhai",
            "Hnahthial",
            "Khawzawl",
            "Kolasib",
            "Lawngtlai",
            "Lunglei",
            "Mamit",
            "Saiha",
            "Saitual",
            "Serchhip"
        ]
    },
    "Nagaland": {
        "lat": 26.1584,
        "lon": 94.5624,
        "radius_km": 120,
        "cities": [
            "Chumoukedima",
            "Dimapur",
            "Kiphire",
            "Kohima",
            "Longleng",
            "Meluri",
            "Mokokchung",
            "Mon",
            "Niuland",
            "Noklak",
            "Peren",
            "Phek",
            "Shamator",
            "Tseminyu",
            "Tuensang",
            "Wokha",
            "Zunheboto"
        ]
    },
    "Tripura": {
        "lat": 23.9408,
        "lon": 91.9882,
        "radius_km": 100,
        "cities": [
            "Dhalai",
            "Ambassa",
            "Gomati",
            "Udaipur",
            "Khowai",
            "North Tripura",
            "Dharmanagar",
            "Sepahijala",
            "Bishramganj",
            "South Tripura",
            "Belonia",
            "Unakoti",
            "Kailashahar",
            "West Tripura",
            "Agartala"
        ]
    },
    "Sikkim": {
        "lat": 27.533,
        "lon": 88.5122,
        "radius_km": 80,
        "cities": [
            "Gangtok",
            "Gyalshing",
            "Pelling",
            "Mangan",
            "Namchi",
            "Pakyong",
            "Soreng"
        ]
    },
    "Goa": {
        "lat": 15.2993,
        "lon": 74.124,
        "radius_km": 65,
        "cities": [
            "North Goa",
            "Panaji",
            "Mapusa",
            "South Goa",
            "Margao",
            "Vasco da Gama",
            "Ponda"
        ]
    },
    "Ladakh": {
        "lat": 34.1526,
        "lon": 77.5771,
        "radius_km": 230,
        "cities": [
            "Leh",
            "Kargil",
            "Diskit",
            "Drass",
            "Nyoma",
            "Padum"
        ]
    },
    "Andaman and Nicobar Islands": {
        "lat": 11.7401,
        "lon": 92.6586,
        "radius_km": 280,
        "cities": [
            "Nicobar",
            "Car Nicobar",
            "Campbell Bay",
            "North and Middle Andaman",
            "Mayabunder",
            "Diglipur",
            "South Andaman",
            "Port Blair",
            "Sri Vijaya Puram"
        ]
    },
    "Chandigarh": {
        "lat": 30.7333,
        "lon": 76.7794,
        "radius_km": 25,
        "cities": [
            "Chandigarh"
        ]
    },
    "Dadra and Nagar Haveli and Daman and Diu": {
        "lat": 20.3974,
        "lon": 72.8328,
        "radius_km": 60,
        "cities": [
            "Dadra and Nagar Haveli",
            "Silvassa",
            "Daman",
            "Diu"
        ]
    },
    "Lakshadweep": {
        "lat": 10.5667,
        "lon": 72.6417,
        "radius_km": 120,
        "cities": [
            "Lakshadweep",
            "Kavaratti",
            "Agatti",
            "Minicoy",
            "Andrott"
        ]
    },
    "Puducherry": {
        "lat": 11.9416,
        "lon": 79.8083,
        "radius_km": 50,
        "cities": [
            "Puducherry",
            "Karaikal",
            "Mahe",
            "Yanam"
        ]
    }
}

PLACE_COORDS = {
    "andhra pradesh": (15.9129, 79.7400), "arunachal pradesh": (28.2180, 94.7278),
    "assam": (26.2006, 92.9376), "bihar": (25.0961, 85.3131),
    "chhattisgarh": (21.2787, 81.8661), "goa": (15.2993, 74.1240),
    "gujarat": (22.2587, 71.1924), "haryana": (29.0588, 76.0856),
    "himachal pradesh": (31.1048, 77.1734), "jharkhand": (23.6102, 85.2799),
    "karnataka": (15.3173, 75.7139), "kerala": (10.8505, 76.2711),
    "madhya pradesh": (22.9734, 78.6569), "maharashtra": (19.7515, 75.7139),
    "manipur": (24.6637, 93.9063), "meghalaya": (25.4670, 91.3662),
    "mizoram": (23.1645, 92.9376), "nagaland": (26.1584, 94.5624),
    "odisha": (20.9517, 85.0985), "punjab": (31.1471, 75.3412),
    "rajasthan": (27.0238, 74.2179), "sikkim": (27.5330, 88.5122),
    "tamil nadu": (11.1271, 78.6569), "telangana": (18.1124, 79.0193),
    "tripura": (23.9408, 91.9882), "uttar pradesh": (26.8467, 80.9462),
    "uttarakhand": (30.0668, 79.0193), "west bengal": (22.9868, 87.8550),
    "jammu and kashmir": (33.7782, 76.5762), "ladakh": (34.1526, 77.5771),
    "andaman": (11.7401, 92.6586), "nicobar": (8.0000, 93.5000),
    "lakshadweep": (10.5667, 72.6417), "puducherry": (11.9416, 79.8083),
    "chandigarh": (30.7333, 76.7794), "delhi": (28.6139, 77.2090),
    "new delhi": (28.6139, 77.2090),
    "lucknow": (26.8467, 80.9462), "varanasi": (25.3176, 82.9739),
    "kanpur": (26.4499, 80.3319), "prayagraj": (25.4358, 81.8463),
    "gorakhpur": (26.7606, 83.3732), "agra": (27.1767, 78.0081),
    "noida": (28.5355, 77.3910), "ghaziabad": (28.6692, 77.4538),
    "meerut": (28.9845, 77.7064), "ayodhya": (26.7922, 82.1998),
    "bareilly": (28.3670, 79.4304), "aligarh": (27.8974, 78.0880),
    "moradabad": (28.8386, 78.7733), "jhansi": (25.4484, 78.5685),
    "mathura": (27.4924, 77.6737), "azamgarh": (26.0739, 83.1859),
    "mumbai": (19.0760, 72.8777), "pune": (18.5204, 73.8567),
    "nagpur": (21.1458, 79.0882), "nashik": (19.9975, 73.7898),
    "thane": (19.2183, 72.9781), "aurangabad": (19.8762, 75.3433),
    "kolkata": (22.5726, 88.3639), "siliguri": (26.7271, 88.3953),
    "durgapur": (23.5204, 87.3119), "asansol": (23.6739, 86.9524),
    "chennai": (13.0827, 80.2707), "coimbatore": (11.0168, 76.9558),
    "madurai": (9.9252, 78.1198), "bengaluru": (12.9716, 77.5946),
    "mysuru": (12.2958, 76.6394), "mangaluru": (12.9141, 74.8560),
    "hyderabad": (17.3850, 78.4867), "warangal": (17.9689, 79.5941),
    "jaipur": (26.9124, 75.7873), "jodhpur": (26.2389, 73.0243),
    "udaipur": (24.5854, 73.7125), "kota": (25.2138, 75.8648),
    "ahmedabad": (23.0225, 72.5714), "surat": (21.1702, 72.8311),
    "vadodara": (22.3072, 73.1812), "rajkot": (22.3039, 70.8022),
    "bhuj": (23.2420, 69.6669), "kutch": (23.7337, 69.8597),
    "patna": (25.5941, 85.1376), "gaya": (24.7914, 85.0002),
    "bhagalpur": (25.2425, 86.9842), "muzaffarpur": (26.1209, 85.3647),
    "darbhanga": (26.1542, 85.8918), "bhopal": (23.2599, 77.4126),
    "indore": (22.7196, 75.8577), "jabalpur": (23.1815, 79.9864),
    "gwalior": (26.2183, 78.1828), "guwahati": (26.1445, 91.7362),
    "silchar": (24.8333, 92.7789), "dibrugarh": (27.4728, 94.9120),
    "bhubaneswar": (20.2961, 85.8245), "cuttack": (20.4625, 85.8830),
    "puri": (19.8135, 85.8312), "dehradun": (30.3165, 78.0322),
    "haridwar": (29.9457, 78.1642), "haldwani": (29.2183, 79.5130),
    "shimla": (31.1048, 77.1734), "manali": (32.2432, 77.1892),
    "dharamshala": (32.2190, 76.3234), "srinagar": (34.0837, 74.7973),
    "jammu": (32.7266, 74.8570), "kargil": (34.5539, 76.1349),
    "leh": (34.1526, 77.5771), "chamba": (32.5530, 76.1250),
    "kinnaur": (31.5800, 78.4100), "kullu": (31.9579, 77.1095),
    "chamoli": (30.4022, 79.3208), "pithoragarh": (29.5829, 80.2181),
    "uttarkashi": (30.7268, 78.4354), "visakhapatnam": (17.6868, 83.2185),
    "vijayawada": (16.5062, 80.6480), "tirupati": (13.6288, 79.4192),
    "kochi": (9.9312, 76.2673), "thiruvananthapuram": (8.5241, 76.9366),
    "kozhikode": (11.2588, 75.7804), "ranchi": (23.3441, 85.3096),
    "jamshedpur": (22.8046, 86.2029), "dhanbad": (23.7957, 86.4304),
    "raipur": (21.2514, 81.6296), "bilaspur": (22.0797, 82.1409),
    "gangtok": (27.3389, 88.6065), "shillong": (25.5788, 91.8933),
    "imphal": (24.8170, 93.9368), "aizawl": (23.7271, 92.7176),
    "kohima": (25.6751, 94.1086), "agartala": (23.8315, 91.2868),
    "itanagar": (27.0844, 93.6053), "panaji": (15.4909, 73.8278),
    "port blair": (11.6234, 92.7265), "ludhiana": (30.9010, 75.8573),
    "amritsar": (31.6340, 74.8723), "gurugram": (28.4595, 77.0266),
    "faridabad": (28.4089, 77.3178),
    "nepal": (28.3949, 84.1240), "kathmandu, nepal": (27.7172, 85.3240),
    "hindu kush, afghanistan": (36.5000, 70.5000), "afghanistan": (34.5553, 69.2075),
    "myanmar": (21.9162, 95.9560), "tibet, china": (29.6500, 91.1000),
    "tajikistan": (38.8610, 71.2761), "pakistan": (30.3753, 69.3451)
}


def read_json(p, d):
    try:
        with open(p, "r", encoding="utf-8") as f:
            return json.load(f)
    except Exception:
        return d


def write_json(p, d):
    with open(p + ".tmp", "w", encoding="utf-8") as f:
        json.dump(d, f, ensure_ascii=False, indent=2)
    os.replace(p + ".tmp", p)


def stable_md5(text):
    return hashlib.md5(str(text or "").encode("utf-8")).hexdigest()[:12]


def format_ist_ms(ms):
    try:
        from datetime import timezone, timedelta
        ist = timezone(timedelta(hours=5, minutes=30))
        return datetime.fromtimestamp(int(ms) / 1000.0, tz=ist).strftime("%d %b %Y, %I:%M:%S %p IST")
    except Exception:
        return ""


def upsert_history_record(entry, status="present", reason="Live on App", now=None):
    """
    Permanently records/updates an alert in alert_history.json.
    Records are NEVER deleted from alert_history.json (Admin Panel permanent archive).
    """
    now_ms = int(now if now is not None else time.time() * 1000)
    hid = str(entry.get("history_id") or entry.get("alert_id") or f"hist_{now_ms}").strip()
    issued_ms = int(entry.get("issued_at_ms") or now_ms)
    expires_ms = int(entry.get("expires_at_ms") or 0)
    ended_ms = entry.get("ended_at_ms")
    if status == "past" and not ended_ms:
        ended_ms = now_ms
    if status == "present":
        ended_ms = None

    with LOCK:
        hist = read_json(HISTORY_FILE, [])
        existing_idx = None
        for idx, item in enumerate(hist):
            if str(item.get("history_id")) == hid or (
                entry.get("alert_id") and str(item.get("alert_id")) == str(entry.get("alert_id"))
            ):
                existing_idx = idx
                break

        if existing_idx is not None:
            rec = hist[existing_idx]
            for k, v in entry.items():
                if v not in (None, "", []):
                    rec[k] = v
            rec["history_id"] = hid
            rec["last_seen_ms"] = now_ms
            rec["status"] = status
            rec["status_reason"] = reason
            if status == "past":
                rec["ended_at_ms"] = rec.get("ended_at_ms") or ended_ms or now_ms
                rec["ended_label"] = format_ist_ms(rec["ended_at_ms"])
            else:
                rec["ended_at_ms"] = None
                rec["ended_label"] = ""
            if not rec.get("issued_label"):
                rec["issued_label"] = format_ist_ms(rec.get("issued_at_ms") or issued_ms)
            hist[existing_idx] = rec
        else:
            rec = dict(entry)
            rec["history_id"] = hid
            rec["issued_at_ms"] = issued_ms
            rec["issued_label"] = entry.get("issued_label") or format_ist_ms(issued_ms)
            rec["expires_at_ms"] = expires_ms
            rec["first_seen_ms"] = now_ms
            rec["last_seen_ms"] = now_ms
            rec["status"] = status
            rec["status_reason"] = reason
            rec["ended_at_ms"] = ended_ms
            rec["ended_label"] = format_ist_ms(ended_ms) if ended_ms else ""
            hist.insert(0, rec)

        write_json(HISTORY_FILE, hist)


def mark_history_past(match_fn, reason, now=None):
    """Transitions matching Present history records to Past without ever deleting them."""
    now_ms = int(now if now is not None else time.time() * 1000)
    with LOCK:
        hist = read_json(HISTORY_FILE, [])
        changed = False
        for rec in hist:
            if rec.get("status") == "present" and match_fn(rec):
                rec["status"] = "past"
                rec["status_reason"] = reason
                rec["ended_at_ms"] = now_ms
                rec["ended_label"] = format_ist_ms(now_ms)
                changed = True
        if changed:
            write_json(HISTORY_FILE, hist)


def reconcile_history_statuses():
    """
    Ensures history Present/Past statuses accurately reflect app visibility
    (USGS 24h auto-clear, Admin alert expiry) while NEVER deleting any history record.
    """
    now_ms = int(time.time() * 1000)
    with LOCK:
        hist = read_json(HISTORY_FILE, [])
        changed = False
        for rec in hist:
            if rec.get("status") != "present":
                continue
            cat = str(rec.get("category") or "").lower()
            src_name = str(rec.get("source") or "").lower()
            issued_ms = int(rec.get("issued_at_ms") or rec.get("first_seen_ms") or 0)
            exp_ms = int(rec.get("expires_at_ms") or 0)

            if ("earthquake" in cat or "usgs" in src_name) and issued_ms > 0 and (now_ms - issued_ms) > ONE_DAY_MS:
                end_t = issued_ms + ONE_DAY_MS
                rec["status"] = "past"
                rec["status_reason"] = "Auto-removed from App (>24h Earthquake rule)"
                rec["ended_at_ms"] = end_t
                rec["ended_label"] = format_ist_ms(end_t)
                changed = True
            elif cat != "imd weather" and exp_ms > 0 and exp_ms <= now_ms:
                rec["status"] = "past"
                rec["status_reason"] = "Expired on App (Permanently Archived in Admin)"
                rec["ended_at_ms"] = exp_ms
                rec["ended_label"] = format_ist_ms(exp_ms)
                changed = True
        if changed:
            write_json(HISTORY_FILE, hist)
        hist.sort(key=lambda x: int(x.get("issued_at_ms") or x.get("first_seen_ms") or 0), reverse=True)
        return hist


def get_auth_record():
    a = read_json(AUTH_FILE, None)
    if a and a.get("username") and a.get("password"):
        return a
    env_u = os.environ.get("ADMIN_USERNAME", "").strip()
    env_p = os.environ.get("ADMIN_PASSWORD", "").strip()
    if env_u and env_p:
        return {"username": env_u, "password": env_p}
    return None


def get_creds():
    c = read_json(CFG_FILE, {})
    return (
        (os.environ.get("ONESIGNAL_APP_ID") or c.get("appId") or "").strip(),
        (os.environ.get("ONESIGNAL_REST_API_KEY") or c.get("apiKey") or "").strip()
    )


def is_red_or_extreme_text(txt, sev=""):
    l = f"{txt} {sev}".lower()
    return (
        sev.strip().lower() == "extreme"
        or "red warning" in l
        or "red alert" in l
        or "red-warning" in l
        or "extremely heavy" in l
    )


def classify_imd(txt):
    l = txt.lower()
    for k, v in [
        ("cyclone", "Cyclone"),
        ("thunderstorm", "Thunderstorm"),
        ("lightning", "Thunderstorm"),
        ("squall", "Thunderstorm"),
        ("heavy rain", "Heavy Rain"),
        ("rainfall", "Heavy Rain"),
        ("rain", "Heavy Rain"),
        ("flood", "Flood"),
        ("cold wave", "Cold Wave / Fog"),
        ("dense fog", "Cold Wave / Fog"),
        ("fog", "Cold Wave / Fog"),
        ("heat wave", "Heat Wave"),
        ("snow", "Snowfall"),
        ("avalanche", "Landslide"),
        ("landslide", "Landslide"),
        ("wind", "Strong Wind"),
        ("hail", "Thunderstorm"),
        ("advisory", "Weather Advisory"),
    ]:
        if k in l:
            if "red warning" in l or "red alert" in l or "red" in l or "extremely heavy" in l or v == "Cyclone":
                sev = "Extreme"
            elif "orange" in l or "very heavy" in l or "severe" in l:
                sev = "Severe"
            else:
                sev = "Moderate"
            return v, sev, "alert_weather"
    if is_red_or_extreme_text(l):
        return "Weather Warning", "Extreme", "alert_weather"
    if "orange" in l or "severe" in l:
        return "Weather Warning", "Severe", "alert_weather"
    return "Weather Advisory", "Advisory", "alert_weather"


def fetch_bytes(url, use_etag=False, extra_headers=None):
    hdrs = {
        "User-Agent": "Mozilla/5.0 (compatible; PWSB-IMD-System/3.0)",
        "Accept": "application/rss+xml, application/xml, application/json, text/xml, */*"
    }
    if extra_headers:
        hdrs.update(extra_headers)
    if use_etag and url in ETAG_CACHE:
        hdrs["If-None-Match"] = ETAG_CACHE[url]["etag"]
    req = urllib.request.Request(url, headers=hdrs)
    try:
        with urllib.request.urlopen(req, timeout=15) as r:
            raw = r.read()
            if use_etag and raw:
                ETAG_CACHE[url] = {"etag": r.headers.get("ETag", ""), "raw": raw}
            return raw
    except urllib.error.HTTPError as e:
        if e.code == 304 and url in ETAG_CACHE:
            return ETAG_CACHE[url]["raw"]
        raise


def push_onesignal(payload):
    app_id, api_key = get_creds()
    if not app_id or not api_key:
        return False
    payload["app_id"] = app_id
    req = urllib.request.Request(
        "https://api.onesignal.com/notifications",
        data=json.dumps(payload).encode("utf-8"),
        method="POST",
        headers={"Content-Type": "application/json", "Authorization": f"Key {api_key}"}
    )
    try:
        with urllib.request.urlopen(req, timeout=15) as r:
            return 200 <= r.status < 300
    except Exception:
        return False


def find_state_for_place(pname):
    low = pname.lower().strip()
    for st_name, info in INDIA_STATE_CITIES.items():
        if st_name.lower() == low:
            return st_name, info.get("cities", [])
        for c in info.get("cities", []):
            if c.lower() == low:
                return st_name, info.get("cities", [])
    return "", []


def poll_imd():
    raw = None
    try:
        raw = fetch_bytes(IMD_CAP_RSS_URL, use_etag=True)
    except Exception as e:
        STATUS["error"] = str(e)

    STATUS["last_checked"] = datetime.now().strftime("%Y-%m-%d %H:%M:%S")
    STATUS["imd_api_configured"] = bool(IMD_API_KEY)
    if not raw:
        return
    STATUS["error"] = ""

    try:
        root = ET.fromstring(raw)
        items = [el for el in root.iter() if el.tag.split("}")[-1].lower() in ("item", "entry")][:45]
    except Exception as e:
        STATUS["error"] = f"XML parse error: {e}"
        return

    STATUS["feed_count"] = len(items)
    parsed_map = []
    seen = read_json(SEEN_FILE, {"seeded": False, "ids": []})
    seen_ids = set(seen.get("ids", []))
    now = int(time.time() * 1000)
    current_imd_uids = set()
    active_imd_records = {}

    for idx, it in enumerate(items):
        title = ""
        desc = ""
        pub = ""
        link = IMD_CAP_RSS_URL
        for c in it:
            ctag = c.tag.split("}")[-1].lower()
            txt = "".join(c.itertext()).strip()
            if ctag == "title" and txt:
                title = txt
            elif ctag in ("description", "summary") and txt:
                desc = txt
            elif ctag in ("pubdate", "updated") and txt:
                pub = txt
            elif ctag == "link":
                href = (c.attrib.get("href") or txt).strip()
                if href:
                    link = href

        if not title:
            continue

        clean_desc = re.sub(r"\s+", " ", re.sub(r"<[^>]+>", " ", html.unescape(desc or title))).strip()
        combined = f"{title} {clean_desc}"
        hazard, sev, snd = classify_imd(combined)

        places = [
            (k.title(), v[0], v[1])
            for k, v in sorted(PLACE_COORDS.items(), key=lambda x: len(x[0]), reverse=True)
            if k in combined.lower() and k not in ("nepal", "afghanistan", "myanmar", "pakistan", "tajikistan")
        ]
        if not places:
            places = [("India (IMD)", 22.5937, 78.9629)]

        areas_str = ", ".join(p[0] for p in places[:5])
        uid = f"{title}|{pub}"
        uid_hash = stable_md5(uid)
        current_imd_uids.add(uid_hash)

        for p_idx, (pname, plat, plon) in enumerate(places[:5]):
            r_km = 220 if hazard == "Cyclone" else (140 if pname != "India (IMD)" else 95)
            st_match, st_cities = find_state_for_place(pname)
            zone_id = f"imd_{stable_md5(f'{title}|{pname}|{pub}')}"
            parsed_map.append({
                "id": zone_id,
                "imd_uid": uid_hash,
                "title": title,
                "description": clean_desc,
                "disaster_type": hazard,
                "severity": sev,
                "full_screen": is_red_or_extreme_text(combined, sev),
                "area": areas_str,
                "place_label": pname,
                "target_state": st_match,
                "covered_cities": st_cities,
                "lat": plat,
                "lon": plon,
                "radius_km": r_km,
                "pubDate": pub,
                "link": link,
                "source": "IMD India Meteorological Department"
            })

        pname, plat, plon = places[0]
        st_match, st_cities = find_state_for_place(pname)
        r_km = 260 if hazard == "Cyclone" else (180 if pname != "India (IMD)" else 0)
        aid = f"imd_auto_{uid_hash}"
        t_mode = "state" if (st_match and pname.lower() == st_match.lower()) else ("geo" if r_km > 0 else "all")
        is_flash = is_red_or_extreme_text(combined, sev)

        # Permanently archive this live IMD alert in Admin Panel history
        upsert_history_record({
            "history_id": f"imd_{uid_hash}",
            "alert_id": aid,
            "imd_uid": uid_hash,
            "title": f"IMD Weather Alert: {title[:110]}",
            "message": clean_desc[:320],
            "disaster_type": hazard,
            "severity": sev,
            "category": "IMD Weather",
            "source": "IMD API / CAP Feed",
            "location": f"Area: {areas_str}",
            "origin_location": areas_str,
            "target_state": st_match,
            "target_city": "" if t_mode == "state" else pname,
            "lat": plat,
            "lon": plon,
            "radius_km": r_km,
            "pubDate": pub,
            "issued_at_ms": now
        }, status="present", reason="Live in IMD API Feed", now=now)

        imd_active_rec = {
            "alert_id": aid,
            "imd_uid": uid_hash,
            "source_type": "imd_auto",
            "title": f"IMD Weather Alert: {title[:90]}",
            "message": f"{clean_desc[:220]} (Area: {areas_str})",
            "disaster_type": hazard,
            "severity": sev,
            "full_screen": is_flash,
            "location": f"Area: {areas_str}",
            "origin_location": areas_str,
            "affected_areas": areas_str,
            "target_mode": t_mode,
            "target_state": st_match,
            "target_city": "" if t_mode == "state" else pname,
            "covered_cities": st_cities,
            "target_lat": plat,
            "target_lon": plon,
            "radius_km": r_km,
            "issued_at_ms": now,
            "expires_at_ms": now + 24 * 3600 * 1000
        }
        active_imd_records[uid_hash] = imd_active_rec

        if uid in seen_ids:
            continue
        seen_ids.add(uid)
        if not seen.get("seeded") or not STATUS.get("auto_push_enabled", True):
            continue

        payload = {
            "target_channel": "push",
            "included_segments": ["All"],
            "headings": {"en": imd_active_rec["title"]},
            "contents": {"en": imd_active_rec["message"]},
            "priority": 10,
            "data": {
                "action": "issue_alert",
                "alert_id": aid,
                "imd_uid": uid_hash,
                "source_type": "imd_auto",
                "full_screen": is_flash,
                "disaster_type": hazard,
                "severity": sev,
                "location": imd_active_rec["location"],
                "origin_location": areas_str,
                "affected_areas": areas_str,
                "target_mode": t_mode,
                "target_state": st_match,
                "target_city": "" if t_mode == "state" else pname,
                "covered_cities": st_cities,
                "sound_type": snd,
                "target_lat": plat,
                "target_lon": plon,
                "radius_km": r_km,
                "issued_at_ms": now,
                "expires_at_ms": imd_active_rec["expires_at_ms"]
            }
        }
        if push_onesignal(payload):
            STATUS["auto_pushed"] += 1

    # Reconcile active_alerts.json strictly against live IMD feed:
    # - Remove any imd_auto alert as soon as IMD removes it from its API/RSS feed
    # - Keep & refresh expiry for imd_auto alerts still live in IMD feed
    with LOCK:
        cur_list = read_json(ACTIVE_FILE, [])
        kept = []
        existing_imd_uids = set()
        for a in cur_list:
            if int(a.get("expires_at_ms", 0)) <= now:
                continue
            is_imd_auto = (
                a.get("source_type") == "imd_auto"
                or str(a.get("alert_id", "")).startswith("imd_auto_")
                or (a.get("imd_uid") and not str(a.get("alert_id", "")).startswith("imd_push_"))
            )
            if is_imd_auto:
                a_uid = a.get("imd_uid", "")
                if a_uid and a_uid in current_imd_uids:
                    a["expires_at_ms"] = now + 24 * 3600 * 1000
                    kept.append(a)
                    existing_imd_uids.add(a_uid)
                # Else: IMD removed it -> auto-removed from App active alerts!
            else:
                kept.append(a)

        for uid_hash, rec in active_imd_records.items():
            if uid_hash not in existing_imd_uids:
                kept.insert(0, rec)

        write_json(ACTIVE_FILE, kept[:50])

    # Mark IMD alerts that disappeared from IMD feed as PAST in permanent Admin history (never deleted!)
    mark_history_past(
        lambda r: str(r.get("category", "")).lower() == "imd weather"
        and r.get("imd_uid")
        and r.get("imd_uid") not in current_imd_uids,
        reason="Cleared by IMD API (Auto-removed from App)",
        now=now
    )

    STATUS["map_zones"] = len(parsed_map)
    write_json(PARSED_FILE, parsed_map)
    write_json(SEEN_FILE, {"seeded": True, "ids": list(seen_ids)[-250:]})


def haversine_km(lat1, lon1, lat2, lon2):
    import math
    r = 6371.0
    p1, p2 = math.radians(lat1), math.radians(lat2)
    dp = math.radians(lat2 - lat1)
    dl = math.radians(lon2 - lon1)
    a = math.sin(dp / 2) ** 2 + math.cos(p1) * math.cos(p2) * math.sin(dl / 2) ** 2
    return 2 * r * math.asin(min(1.0, math.sqrt(a)))


def build_earthquake_alert_text(mag):
    m_val = float(mag or 0.0)
    m_str = f"{m_val:.1f}"
    title = "Earthquake Warning"
    if m_val < 4.0:
        msg = (
            f"Mild tremors detected in your area with a magnitude of M {m_str}. "
            "No damage is expected. Stay calm and continue your normal activities."
        )
        sev = "Low"
    elif m_val < 5.0:
        msg = (
            f"Moderate shaking of magnitude M {m_str} reported nearby. "
            "Stay away from windows, glass, and heavy objects that could fall. Be prepared for aftershocks."
        )
        sev = "Moderate"
    else:
        msg = (
            f"Strong earthquake of magnitude M {m_str} detected! "
            "DROP, COVER, and HOLD ON immediately. Move to an open area away from buildings, trees, and power lines once shaking stops."
        )
        sev = "Extreme"
    return title, msg, sev


def estimated_felt_radius_km(mag):
    if mag >= 7.0:
        return 950
    if mag >= 6.0:
        return 620
    if mag >= 5.0:
        return 380
    if mag >= 4.2:
        return 210
    if mag >= 3.5:
        return 120
    return 70


def affected_indian_zones(lat, lon, felt_radius_km):
    impacted_states = []
    impacted_cities = []
    for st_name, info in INDIA_STATE_CITIES.items():
        st_dist = haversine_km(lat, lon, info["lat"], info["lon"])
        state_hit = st_dist <= felt_radius_km
        for c in info.get("cities", []):
            c_coord = PLACE_COORDS.get(c.lower())
            if c_coord and haversine_km(lat, lon, c_coord[0], c_coord[1]) <= felt_radius_km:
                state_hit = True
                if c not in impacted_cities:
                    impacted_cities.append(c)
        if state_hit:
            impacted_states.append(st_name)
            for c in info.get("cities", []):
                if c not in impacted_cities:
                    impacted_cities.append(c)
    return impacted_states, impacted_cities


def is_india_place_text(place, lat, lon):
    p = str(place or "").lower()
    foreign = (
        "afghanistan", "tajikistan", "china", "xizang", "tibet", "myanmar", "burma",
        "pakistan", "nepal", "bhutan", "bangladesh", "sri lanka", "kyrgyzstan",
        "uzbekistan", "turkmenistan", "iran", "oman", "thailand", "laos",
        "indonesia", "maldives", "kazakhstan"
    )
    if any(k in p for k in foreign):
        return False
    if p.endswith(", india") or " india" in p:
        return True
    return (8.0 <= lat <= 32.0) and (70.0 <= lon <= 88.5)


def poll_usgs_earthquakes():
    raw = None
    try:
        raw = fetch_bytes(USGS_URL)
    except Exception as e:
        QUAKE_STATUS["error"] = str(e)
        return

    QUAKE_STATUS["last_checked"] = datetime.now().strftime("%Y-%m-%d %H:%M:%S")
    if not raw:
        return
    QUAKE_STATUS["error"] = ""

    try:
        geo = json.loads(raw.decode("utf-8"))
        features = geo.get("features") or []
    except Exception as e:
        QUAKE_STATUS["error"] = f"USGS JSON parse error: {e}"
        return

    QUAKE_STATUS["feed_count"] = len(features)
    seen = read_json(SEEN_QUAKES_FILE, {"seeded": False, "ids": []})
    seen_ids = set(seen.get("ids", []))
    now = int(time.time() * 1000)

    # Prune any earthquake active alerts older than 24h (1 day) from App active_alerts.json
    with LOCK:
        cur_active = read_json(ACTIVE_FILE, [])
        pruned_active = []
        for a in cur_active:
            if int(a.get("expires_at_ms", 0)) <= now:
                continue
            is_eq = (
                str(a.get("disaster_type", "")).lower() == "earthquake"
                or str(a.get("alert_id", "")).startswith("usgs_eq_")
                or str(a.get("alert_id", "")).startswith("eq_push_")
            )
            if is_eq:
                ev_t = int(a.get("event_time_ms") or a.get("issued_at_ms") or now)
                if (now - ev_t) > ONE_DAY_MS:
                    continue
            pruned_active.append(a)
        if len(pruned_active) != len(cur_active):
            write_json(ACTIVE_FILE, pruned_active)

    for idx, f in enumerate(features[:60]):
        eid = str(f.get("id") or f"usgs_{idx}")
        props = f.get("properties") or {}
        geom = f.get("geometry") or {}
        coords = geom.get("coordinates") or [78.9629, 22.5937, 10.0]
        lon = float(coords[0] or 78.9629)
        lat = float(coords[1] or 22.5937)
        depth = float(coords[2] or 10.0)
        mag = float(props.get("mag") or 0.0)
        place = str(props.get("place") or "South Asia Region").strip()
        event_time = int(props.get("time") or now)

        in_india = is_india_place_text(place, lat, lon)
        felt_km = estimated_felt_radius_km(mag)
        sev = "Extreme" if mag >= 5.2 else ("Severe" if mag >= 4.2 else ("Moderate" if mag >= 3.5 else "Low"))

        # Permanently archive India M2.8+ and Cross-Border M4.2+ earthquakes in Admin Panel History
        if (in_india and mag >= 2.8) or (not in_india and mag >= 4.2):
            within_24h = (now - event_time) <= ONE_DAY_MS
            upsert_history_record({
                "history_id": f"usgs_{eid}",
                "alert_id": f"usgs_eq_{eid}",
                "title": f"M {mag:.1f} Earthquake - {place}",
                "message": f"USGS Earthquake API: Magnitude {mag:.1f} at {place} (Depth {depth:.1f} km, Felt Radius ~{felt_km} km).",
                "disaster_type": "Earthquake",
                "severity": sev,
                "category": "Earthquake",
                "source": "USGS Earthquake API" if in_india else "USGS Cross-Border Impact",
                "magnitude": f"{mag:.1f}",
                "depth": f"{depth:.1f} km",
                "location": f"Origin: {place}",
                "origin_location": place,
                "lat": lat,
                "lon": lon,
                "radius_km": felt_km,
                "issued_at_ms": event_time,
                "expires_at_ms": event_time + ONE_DAY_MS,
                "ended_at_ms": None if within_24h else (event_time + ONE_DAY_MS)
            },
            status="present" if within_24h else "past",
            reason="Live on App (within 24h USGS window)" if within_24h else "Auto-removed from App (>24h Earthquake rule)",
            now=now)

        # Only trigger real-time push on fresh earthquakes within the last 30 minutes
        if (now - event_time) > 30 * 60 * 1000:
            seen_ids.add(eid)
            continue

        if eid in seen_ids:
            continue
        seen_ids.add(eid)

        if not seen.get("seeded") or not QUAKE_STATUS.get("auto_push_enabled", True):
            continue

        if mag < 3.0:
            continue

        impacted_states, impacted_cities = affected_indian_zones(lat, lon, felt_km)
        if not impacted_states and not impacted_cities:
            continue

        is_flash = True
        primary_state = impacted_states[0] if impacted_states else ""
        affected_label = ", ".join(impacted_states[:4]) if impacted_states else place
        aid = f"usgs_eq_{eid}"
        title_txt, msg_txt, sev = build_earthquake_alert_text(mag)
        QUAKE_STATUS["last_event"] = f"{title_txt} (M{mag:.1f} - {place})"

        # Stay on App Live Banner / Feed / Map for exactly 1 day (24h) from earthquake event_time, then auto-delete
        eq_expires_at = event_time + ONE_DAY_MS
        rec = {
            "alert_id": aid,
            "source_type": "usgs_auto",
            "title": title_txt,
            "message": msg_txt,
            "disaster_type": "Earthquake",
            "severity": sev,
            "full_screen": is_flash,
            "magnitude": f"{mag:.1f}",
            "depth": f"{depth:.1f} km",
            "location": f"Origin: {place}",
            "origin_location": place,
            "affected_areas": affected_label,
            "target_mode": "geo",
            "target_state": primary_state,
            "target_city": "",
            "covered_cities": impacted_cities,
            "target_lat": lat,
            "target_lon": lon,
            "origin_lat": lat,
            "origin_lon": lon,
            "radius_km": felt_km,
            "event_time_ms": event_time,
            "issued_at_ms": event_time,
            "expires_at_ms": eq_expires_at
        }

        with LOCK:
            cur_list = [a for a in read_json(ACTIVE_FILE, []) if int(a.get("expires_at_ms", 0)) > now and a.get("alert_id") != aid]
            cur_list.insert(0, rec)
            write_json(ACTIVE_FILE, cur_list[:50])

        payload = {
            "target_channel": "push",
            "included_segments": ["All"],
            "headings": {"en": title_txt[:95]},
            "contents": {"en": msg_txt[:220]},
            "priority": 10,
            "data": {
                "action": "issue_alert",
                "alert_id": aid,
                "full_screen": is_flash,
                "disaster_type": "Earthquake",
                "severity": sev,
                "magnitude": f"{mag:.1f}",
                "location": rec["location"],
                "origin_location": place,
                "affected_areas": affected_label,
                "target_mode": "geo",
                "target_state": primary_state,
                "target_city": "",
                "covered_cities": impacted_cities,
                "sound_type": "siren_earthquake",
                "target_lat": lat,
                "target_lon": lon,
                "radius_km": felt_km,
                "issued_at_ms": event_time,
                "expires_at_ms": eq_expires_at
            }
        }
        if push_onesignal(payload):
            QUAKE_STATUS["auto_pushed"] += 1

    write_json(SEEN_QUAKES_FILE, {"seeded": True, "ids": list(seen_ids)[-300:]})
    reconcile_history_statuses()


def process_scheduled_alerts():
    now_ms = int(time.time() * 1000)
    due_jobs = []
    with LOCK:
        jobs = read_json(SCHEDULED_FILE, [])
        changed = False
        for job in jobs:
            if job.get("status") != "pending":
                continue
            if int(job.get("scheduled_at_ms") or 0) <= now_ms:
                job["status"] = "processing"
                due_jobs.append(job)
                changed = True
        if changed:
            write_json(SCHEDULED_FILE, jobs)

    if not due_jobs:
        return

    for job in due_jobs:
        rec = dict(job.get("active_record") or {})
        payload = json.loads(json.dumps(job.get("onesignal_payload") or {}))
        dur_ms = int(job.get("duration_ms") or (6 * 3600 * 1000))
        dtype = str(rec.get("disaster_type") or "General Crisis")
        if dtype.lower() == "earthquake":
            dur_ms = min(dur_ms, ONE_DAY_MS)
        exp_ms = now_ms + dur_ms
        aid = f"sched_{now_ms}_{stable_md5(job.get('schedule_id', str(now_ms)))[:6]}"

        rec["alert_id"] = aid
        rec["issued_at_ms"] = now_ms
        rec["expires_at_ms"] = exp_ms

        if "data" not in payload or not isinstance(payload["data"], dict):
            payload["data"] = {}
        payload["data"]["alert_id"] = aid
        payload["data"]["issued_at_ms"] = now_ms
        payload["data"]["expires_at_ms"] = exp_ms

        with LOCK:
            cur_active = [
                a for a in read_json(ACTIVE_FILE, [])
                if a.get("alert_id") != aid and int(a.get("expires_at_ms", 0)) > now_ms
            ]
            cur_active.insert(0, rec)
            write_json(ACTIVE_FILE, cur_active[:50])

        cat = "Earthquake" if dtype.lower() == "earthquake" else (
            "IMD Weather" if "imd" in str(rec.get("title", "")).lower() else "Scheduled Alert"
        )
        upsert_history_record({
            "history_id": aid,
            "alert_id": aid,
            "title": rec.get("title", "PWSB Scheduled Alert"),
            "message": rec.get("message", ""),
            "disaster_type": dtype,
            "severity": rec.get("severity", "Severe"),
            "category": cat,
            "source": "PWSB Scheduled Console",
            "magnitude": rec.get("magnitude", ""),
            "depth": rec.get("depth", ""),
            "location": rec.get("location", "India"),
            "origin_location": rec.get("origin_location", rec.get("location", "India")),
            "target_state": rec.get("target_state", ""),
            "target_city": rec.get("target_city", ""),
            "lat": rec.get("target_lat", 0.0),
            "lon": rec.get("target_lon", 0.0),
            "radius_km": rec.get("radius_km", 0),
            "issued_at_ms": now_ms,
            "expires_at_ms": exp_ms
        }, status="present", reason="Auto-Sent on Scheduled Date & Time", now=now_ms)

        pushed = push_onesignal(payload)

        with LOCK:
            jobs = read_json(SCHEDULED_FILE, [])
            for j in jobs:
                if j.get("schedule_id") == job.get("schedule_id"):
                    j["status"] = "sent"
                    j["sent_at_ms"] = now_ms
                    j["sent_label"] = format_ist_ms(now_ms)
                    j["pushed"] = pushed
                    j["alert_id"] = aid
            write_json(SCHEDULED_FILE, jobs[-200:])


def schedule_worker():
    while True:
        try:
            process_scheduled_alerts()
        except Exception:
            pass
        time.sleep(5)


def worker():
    tick = 0
    while True:
        try:
            poll_usgs_earthquakes()
        except Exception as e:
            QUAKE_STATUS["error"] = str(e)
        if tick % 3 == 0:
            try:
                poll_imd()
            except Exception as e:
                STATUS["error"] = str(e)
        tick += 1
        time.sleep(60)


class Handler(SimpleHTTPRequestHandler):
    def __init__(self, *a, **kw):
        super().__init__(*a, directory=BASE_DIR, **kw)

    def end_headers(self):
        self.send_header("Access-Control-Allow-Origin", "*")
        self.send_header("Access-Control-Allow-Methods", "GET, POST, OPTIONS")
        self.send_header("Access-Control-Allow-Headers", "Content-Type, Authorization")
        super().end_headers()

    def do_OPTIONS(self):
        self.send_response(204)
        self.end_headers()

    def send_json(self, code, obj):
        raw = json.dumps(obj, ensure_ascii=False).encode("utf-8")
        self.send_response(code)
        self.send_header("Content-Type", "application/json; charset=utf-8")
        self.send_header("Content-Length", str(len(raw)))
        self.end_headers()
        self.wfile.write(raw)

    def body_json(self):
        n = int(self.headers.get("Content-Length", 0))
        return json.loads(self.rfile.read(n).decode("utf-8")) if n > 0 else {}

    def do_GET(self):
        p = urllib.parse.urlparse(self.path)
        if p.path == "/api/health":
            self.send_json(200, {"ok": True, "onesignal_ready": all(get_creds()), "imd": STATUS, "usgs_quakes": QUAKE_STATUS})
            return
        if p.path == "/api/earthquakes/status":
            self.send_json(200, {"onesignal_ready": all(get_creds()), "status": QUAKE_STATUS})
            return
        if p.path == "/api/locations":
            self.send_json(200, {"states": INDIA_STATE_CITIES, "coords": PLACE_COORDS})
            return
        if p.path == "/api/imd-status":
            self.send_json(200, {"onesignal_ready": all(get_creds()), "status": STATUS})
            return
        if p.path in ("/api/imd-alerts", "/api/imd/sync-now"):
            if p.path == "/api/imd/sync-now" or STATUS.get("last_checked") == "Starting...":
                poll_imd()
            data = read_json(PARSED_FILE, [])
            if p.path == "/api/imd/sync-now":
                self.send_json(200, {"ok": True, "status": STATUS, "alerts": data})
            else:
                self.send_json(200, data)
            return
        if p.path == "/api/alert-history":
            qs = urllib.parse.parse_qs(p.query)
            status_f = qs.get("status", ["all"])[0].strip().lower()
            cat_f = qs.get("category", ["all"])[0].strip().lower()
            q_txt = qs.get("q", [""])[0].strip().lower()
            all_hist = reconcile_history_statuses()
            summary = {
                "total": len(all_hist),
                "present": sum(1 for x in all_hist if x.get("status") == "present"),
                "past": sum(1 for x in all_hist if x.get("status") == "past"),
                "earthquakes": sum(1 for x in all_hist if str(x.get("category", "")).lower() == "earthquake"),
                "imd": sum(1 for x in all_hist if str(x.get("category", "")).lower() == "imd weather"),
                "manual": sum(1 for x in all_hist if str(x.get("category", "")).lower() not in ("earthquake", "imd weather")),
            }
            filtered = []
            for x in all_hist:
                if status_f in ("present", "past") and x.get("status") != status_f:
                    continue
                xc = str(x.get("category", "")).lower()
                if cat_f == "earthquake" and xc != "earthquake":
                    continue
                if cat_f == "imd" and xc != "imd weather":
                    continue
                if cat_f == "manual" and xc in ("earthquake", "imd weather"):
                    continue
                if q_txt:
                    hay = f"{x.get('title','')} {x.get('message','')} {x.get('location','')} {x.get('origin_location','')} {x.get('disaster_type','')} {x.get('severity','')} {x.get('magnitude','')} {x.get('target_state','')} {x.get('target_city','')}".lower()
                    if q_txt not in hay:
                        continue
                filtered.append(x)
            self.send_json(200, {"ok": True, "summary": summary, "items": filtered})
            return
        if p.path == "/api/imd/city-forecast":
            qs = urllib.parse.parse_qs(p.query)
            station_id = qs.get("id", [""])[0].strip()
            if not IMD_API_KEY or not station_id:
                self.send_json(400, {
                    "ok": False,
                    "message": "Set IMD_API_KEY in Render Environment and pass ?id=<IMD_STATION_ID>.",
                    "endpoint": f"{IMD_API_BASE_URL}/cityforecast?id={station_id}"
                })
                return
            try:
                url = f"{IMD_API_BASE_URL}/cityforecast?id={urllib.parse.quote(station_id)}"
                raw = fetch_bytes(
                    url,
                    extra_headers={"x-api-key": IMD_API_KEY, "Authorization": f"Bearer {IMD_API_KEY}"}
                )
                self.send_response(200)
                self.send_header("Content-Type", "application/json; charset=utf-8")
                self.send_header("Content-Length", str(len(raw)))
                self.end_headers()
                self.wfile.write(raw)
            except Exception as e:
                self.send_json(502, {"ok": False, "error": str(e)})
            return
        if p.path == "/api/auth":
            a = get_auth_record()
            self.send_json(200, {"configured": bool(a)})
            return
        if p.path == "/api/active-alerts":
            now = int(time.time() * 1000)
            valid = []
            for a in read_json(ACTIVE_FILE, []):
                if int(a.get("expires_at_ms", 0)) <= now:
                    continue
                is_eq = (
                    str(a.get("disaster_type", "")).lower() == "earthquake"
                    or str(a.get("alert_id", "")).startswith("usgs_eq_")
                    or str(a.get("alert_id", "")).startswith("eq_push_")
                )
                if is_eq:
                    ev_t = int(a.get("event_time_ms") or a.get("issued_at_ms") or now)
                    if (now - ev_t) > ONE_DAY_MS:
                        continue
                valid.append(a)
            self.send_json(200, valid)
            return
        if p.path == "/api/earthquakes":
            try:
                qs = urllib.parse.parse_qs(p.query)
                only_24h = qs.get("only_24h", ["0"])[0].strip() in ("1", "true", "yes")
                raw = fetch_bytes(USGS_URL)
                if only_24h:
                    now = int(time.time() * 1000)
                    geo = json.loads(raw.decode("utf-8"))
                    feats = geo.get("features") or []
                    geo["features"] = [
                        f for f in feats
                        if (now - int((f.get("properties") or {}).get("time") or 0)) <= ONE_DAY_MS
                    ]
                    self.send_json(200, geo)
                    return
                self.send_response(200)
                self.send_header("Content-Type", "application/json; charset=utf-8")
                self.send_header("Content-Length", str(len(raw)))
                self.end_headers()
                self.wfile.write(raw)
            except Exception as e:
                self.send_json(502, {"error": str(e)})
            return
        if p.path == "/api/scheduled-alerts":
            process_scheduled_alerts()
            jobs = read_json(SCHEDULED_FILE, [])
            jobs.sort(key=lambda x: (0 if x.get("status") == "pending" else 1, int(x.get("scheduled_at_ms") or 0)))
            self.send_json(200, jobs)
            return
        super().do_GET()

    def do_POST(self):
        p, d = urllib.parse.urlparse(self.path).path, self.body_json()
        if p == "/api/config":
            write_json(CFG_FILE, {"appId": d.get("appId", ""), "apiKey": d.get("apiKey", "")})
            self.send_json(200, {"ok": True, "onesignal_ready": all(get_creds())})
            return
        if p == "/api/login":
            a = get_auth_record()
            if not a:
                self.send_json(200, {"ok": True, "username": ""})
                return
            u = str(d.get("username", "")).strip()
            pw = str(d.get("password", "")).strip()
            if u == a.get("username") and pw == a.get("password"):
                self.send_json(200, {"ok": True, "username": u})
            else:
                self.send_json(401, {"ok": False, "error": "Invalid username or password."})
            return
        if p == "/api/auth":
            write_json(AUTH_FILE, d)
            self.send_json(200, {"ok": True})
            return
        if p == "/api/imd/auto-push":
            STATUS["auto_push_enabled"] = bool(d.get("enabled", True))
            self.send_json(200, {"ok": True, "auto_push_enabled": STATUS["auto_push_enabled"]})
            return
        if p == "/api/active-alerts":
            now = int(time.time() * 1000)
            dtype = str(d.get("disaster_type") or "General Crisis")
            issued_ms = int(d.get("issued_at_ms") or now)
            exp_ms = int(d.get("expires_at_ms") or (issued_ms + 6 * 3600 * 1000))
            if dtype.lower() == "earthquake":
                exp_ms = min(exp_ms, issued_ms + ONE_DAY_MS)
                d["expires_at_ms"] = exp_ms
            with LOCK:
                items = [
                    a for a in read_json(ACTIVE_FILE, [])
                    if a.get("alert_id") != d.get("alert_id") and int(a.get("expires_at_ms", 0)) > now
                ]
                items.insert(0, d)
                write_json(ACTIVE_FILE, items[:50])
            aid = str(d.get("alert_id") or f"pwsb_{now}")
            cat = "Earthquake" if dtype.lower() == "earthquake" else ("IMD Weather" if aid.startswith("imd_") else "Admin / Manual")
            upsert_history_record({
                "history_id": aid,
                "alert_id": aid,
                "title": d.get("title", "PWSB Alert"),
                "message": d.get("message", ""),
                "disaster_type": dtype,
                "severity": d.get("severity", "Severe"),
                "category": cat,
                "source": "PWSB Admin Console",
                "magnitude": d.get("magnitude", ""),
                "depth": d.get("depth", ""),
                "location": d.get("location", "India"),
                "origin_location": d.get("origin_location", d.get("location", "India")),
                "target_state": d.get("target_state", ""),
                "target_city": d.get("target_city", ""),
                "lat": d.get("target_lat", 0.0),
                "lon": d.get("target_lon", 0.0),
                "radius_km": d.get("radius_km", 0),
                "issued_at_ms": issued_ms,
                "expires_at_ms": exp_ms
            }, status="present", reason="Published Live on App", now=now)
            self.send_json(200, {"ok": True})
            return
        if p == "/api/active-alerts/revoke":
            now = int(time.time() * 1000)
            aid = str(d.get("alert_id", "")).strip()
            with LOCK:
                cur_items = read_json(ACTIVE_FILE, [])
                revoked_ids = {a.get("alert_id") for a in cur_items} if aid == "ALL" else {aid}
                write_json(
                    ACTIVE_FILE,
                    [] if aid == "ALL" else [a for a in cur_items if a.get("alert_id") != aid]
                )
            # Permanent Admin Archive: NEVER delete from alert_history.json, only mark as Past
            mark_history_past(
                lambda r: (aid == "ALL") or (r.get("alert_id") in revoked_ids) or (r.get("history_id") in revoked_ids),
                reason="Revoked from App (Permanently Archived in Admin)",
                now=now
            )
            self.send_json(200, {"ok": True})
            return
        if p == "/api/imd/sync-now":
            poll_imd()
            self.send_json(200, {"ok": True, "status": STATUS, "alerts": read_json(PARSED_FILE, [])})
            return
        if p == "/api/earthquakes/sync-now":
            poll_usgs_earthquakes()
            self.send_json(200, {"ok": True, "status": QUAKE_STATUS})
            return
        if p == "/api/earthquakes/simulate":
            now = int(time.time() * 1000)
            mag = float(d.get("magnitude", 5.2) or 5.2)
            target_state = str(d.get("target_state", "Uttar Pradesh")).strip()
            target_city = str(d.get("target_city", "Lucknow")).strip()
            t_mode = str(d.get("target_mode", "all")).strip().lower()
            st_match, st_cities = find_state_for_place(target_state or target_city)
            coords = PLACE_COORDS.get((target_city or target_state).lower(), (26.8467, 80.9462))
            place_lbl = "All India" if t_mode == "all" else (target_state if t_mode == "state" else (f"{target_city}, {target_state}" if target_state else target_city))
            aid = f"usgs_eq_sim_{now}"
            title_txt, msg_txt, sim_sev = build_earthquake_alert_text(mag)
            rec = {
                "alert_id": aid,
                "title": title_txt,
                "message": msg_txt,
                "disaster_type": "Earthquake",
                "severity": sim_sev,
                "full_screen": True,
                "magnitude": f"{mag:.1f}",
                "location": "Target: All India" if t_mode == "all" else f"Origin: {place_lbl}",
                "origin_location": place_lbl,
                "affected_areas": place_lbl,
                "target_mode": t_mode,
                "target_state": "" if t_mode == "all" else (st_match or target_state),
                "target_city": "" if t_mode in ("all", "state") else target_city,
                "covered_cities": [] if t_mode == "all" else (st_cities if t_mode == "state" else ([target_city] if target_city else [])),
                "target_lat": coords[0],
                "target_lon": coords[1],
                "radius_km": 0 if t_mode == "all" else (240 if t_mode == "state" else 120),
                "issued_at_ms": now,
                "expires_at_ms": now + 30 * 60 * 1000
            }
            with LOCK:
                cur_list = [a for a in read_json(ACTIVE_FILE, []) if int(a.get("expires_at_ms", 0)) > now]
                cur_list.insert(0, rec)
                write_json(ACTIVE_FILE, cur_list[:50])
            upsert_history_record({
                "history_id": aid,
                "alert_id": aid,
                "title": title_txt,
                "message": msg_txt,
                "disaster_type": "Earthquake",
                "severity": rec["severity"],
                "category": "Earthquake",
                "source": "USGS Test / Admin Console",
                "magnitude": rec["magnitude"],
                "depth": "10.0 km",
                "location": rec["location"],
                "origin_location": place_lbl,
                "target_state": rec["target_state"],
                "target_city": rec["target_city"],
                "lat": coords[0],
                "lon": coords[1],
                "radius_km": rec["radius_km"],
                "issued_at_ms": now,
                "expires_at_ms": rec["expires_at_ms"]
            }, status="present", reason="Published Live on App (Test)", now=now)
            pushed = push_onesignal({
                "target_channel": "push",
                "included_segments": ["All"],
                "headings": {"en": title_txt[:95]},
                "contents": {"en": msg_txt[:220]},
                "priority": 10,
                "data": {
                    "action": "issue_alert",
                    "alert_id": aid,
                    "full_screen": True,
                    "disaster_type": "Earthquake",
                    "severity": rec["severity"],
                    "magnitude": f"{mag:.1f}",
                    "location": rec["location"],
                    "origin_location": place_lbl,
                    "affected_areas": place_lbl,
                    "target_mode": t_mode,
                    "target_state": rec["target_state"],
                    "target_city": rec["target_city"],
                    "covered_cities": rec["covered_cities"],
                    "sound_type": "siren_earthquake",
                    "target_lat": coords[0],
                    "target_lon": coords[1],
                    "radius_km": rec["radius_km"],
                    "issued_at_ms": now,
                    "expires_at_ms": rec["expires_at_ms"]
                }
            })
            self.send_json(200, {"ok": True, "pushed": pushed, "alert": rec})
            return
        if p == "/api/imd/simulate":
            now = int(time.time() * 1000)
            level = str(d.get("level", "red")).strip().lower()
            hazard = str(d.get("disaster_type", "Dense Fog / Heavy Rain")).strip()
            target_state = str(d.get("target_state", "Uttar Pradesh")).strip()
            target_city = str(d.get("target_city", "Lucknow")).strip()
            t_mode = str(d.get("target_mode", "city")).strip().lower()
            st_match, st_cities = find_state_for_place(target_state or target_city)
            coords = PLACE_COORDS.get((target_city or target_state).lower(), (26.8467, 80.9462))
            is_red = level in ("red", "extreme")
            sev = "Extreme" if is_red else ("Severe" if level == "orange" else "Moderate")
            badge_txt = "RED WARNING" if is_red else ("ORANGE ALERT" if level == "orange" else "YELLOW ALERT")
            area_lbl = target_state if t_mode == "state" else (f"{target_city}, {target_state}" if target_state else target_city)
            aid = f"imd_push_{now}"
            title_txt = f"IMD {badge_txt}: {hazard} in {area_lbl}"
            msg_txt = f"India Meteorological Department issued {badge_txt} for {hazard} affecting {area_lbl}. Follow official safety advisories."
            rec = {
                "alert_id": aid,
                "title": title_txt,
                "message": msg_txt,
                "disaster_type": hazard,
                "severity": sev,
                "full_screen": is_red,
                "location": f"Area: {area_lbl}",
                "origin_location": area_lbl,
                "affected_areas": area_lbl,
                "target_mode": t_mode,
                "target_state": st_match or target_state,
                "target_city": "" if t_mode == "state" else target_city,
                "covered_cities": st_cities if t_mode == "state" else ([target_city] if target_city else []),
                "target_lat": coords[0],
                "target_lon": coords[1],
                "radius_km": 220 if t_mode == "state" else 60,
                "issued_at_ms": now,
                "expires_at_ms": now + 4 * 3600 * 1000
            }
            with LOCK:
                cur_list = [a for a in read_json(ACTIVE_FILE, []) if int(a.get("expires_at_ms", 0)) > now]
                cur_list.insert(0, rec)
                write_json(ACTIVE_FILE, cur_list[:50])
            upsert_history_record({
                "history_id": aid,
                "alert_id": aid,
                "title": title_txt,
                "message": msg_txt,
                "disaster_type": hazard,
                "severity": sev,
                "category": "IMD Weather",
                "source": "IMD Test / Admin Console",
                "location": rec["location"],
                "origin_location": area_lbl,
                "target_state": rec["target_state"],
                "target_city": rec["target_city"],
                "lat": coords[0],
                "lon": coords[1],
                "radius_km": rec["radius_km"],
                "issued_at_ms": now,
                "expires_at_ms": rec["expires_at_ms"]
            }, status="present", reason="Published Live on App (IMD Test)", now=now)
            pushed = push_onesignal({
                "target_channel": "push",
                "included_segments": ["All"],
                "headings": {"en": title_txt[:95]},
                "contents": {"en": msg_txt[:220]},
                "priority": 10,
                "data": {
                    "action": "issue_alert",
                    "alert_id": aid,
                    "full_screen": is_red,
                    "disaster_type": hazard,
                    "severity": sev,
                    "location": rec["location"],
                    "origin_location": area_lbl,
                    "affected_areas": area_lbl,
                    "target_mode": t_mode,
                    "target_state": rec["target_state"],
                    "target_city": rec["target_city"],
                    "covered_cities": rec["covered_cities"],
                    "sound_type": "alert_weather",
                    "target_lat": coords[0],
                    "target_lon": coords[1],
                    "radius_km": rec["radius_km"],
                    "issued_at_ms": now,
                    "expires_at_ms": rec["expires_at_ms"]
                }
            })
            self.send_json(200, {"ok": True, "pushed": pushed, "alert": rec})
            return
        if p == "/api/onesignal":
            auth = self.headers.get("Authorization", "")
            if auth.lower().startswith("key ") and d.get("app_id"):
                write_json(CFG_FILE, {"appId": d["app_id"], "apiKey": auth[4:].strip()})
            req = urllib.request.Request(
                "https://api.onesignal.com/notifications",
                data=json.dumps(d).encode("utf-8"),
                method="POST",
                headers={"Content-Type": "application/json; charset=utf-8", "Authorization": auth}
            )
            try:
                with urllib.request.urlopen(req, timeout=15) as r:
                    raw = r.read()
                    self.send_response(r.status)
                    self.send_header("Content-Type", "application/json; charset=utf-8")
                    self.send_header("Content-Length", str(len(raw)))
                    self.end_headers()
                    self.wfile.write(raw)
            except urllib.error.HTTPError as e:
                raw = e.read()
                self.send_response(e.code)
                self.send_header("Content-Type", "application/json; charset=utf-8")
                self.send_header("Content-Length", str(len(raw)))
                self.end_headers()
                self.wfile.write(raw)
            return
        if p == "/api/scheduled-alerts":
            now_ms = int(time.time() * 1000)
            sched_ms = int(d.get("scheduled_at_ms") or 0)
            if sched_ms <= 0:
                self.send_json(400, {"ok": False, "error": "Invalid scheduled date/time."})
                return
            sid = str(d.get("schedule_id") or f"job_{now_ms}_{stable_md5(str(d))[:6]}")
            job = {
                "schedule_id": sid,
                "scheduled_at_ms": sched_ms,
                "scheduled_label": format_ist_ms(sched_ms),
                "created_at_ms": now_ms,
                "duration_ms": int(d.get("duration_ms") or (6 * 3600 * 1000)),
                "status": "pending",
                "active_record": d.get("active_record") or {},
                "onesignal_payload": d.get("onesignal_payload") or {}
            }
            with LOCK:
                jobs = read_json(SCHEDULED_FILE, [])
                jobs.append(job)
                write_json(SCHEDULED_FILE, jobs[-200:])
            if sched_ms <= now_ms:
                process_scheduled_alerts()
            self.send_json(200, {"ok": True, "job": job})
            return
        if p == "/api/scheduled-alerts/cancel":
            sid = str(d.get("schedule_id") or "").strip()
            with LOCK:
                jobs = read_json(SCHEDULED_FILE, [])
                if sid == "ALL":
                    jobs = [j for j in jobs if j.get("status") != "pending"]
                else:
                    jobs = [j for j in jobs if j.get("schedule_id") != sid]
                write_json(SCHEDULED_FILE, jobs)
            self.send_json(200, {"ok": True})
            return
        self.send_json(404, {"error": "Not found"})


if __name__ == "__main__":
    threading.Thread(target=worker, daemon=True).start()
    threading.Thread(target=schedule_worker, daemon=True).start()
    ThreadingHTTPServer(("0.0.0.0", int(os.environ.get("PORT", "8080"))), Handler).serve_forever()
