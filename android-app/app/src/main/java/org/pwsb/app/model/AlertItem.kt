package org.pwsb.app.model

data class AlertItem(
    val id: String,
    val title: String,
    val description: String,
    val disasterType: String,
    val severity: String,
    val location: String,
    val timestamp: String,
    val source: String,
    val link: String = "",
    val lat: Double = 0.0,
    val lon: Double = 0.0,
    val radiusKm: Double = 0.0,
    val issuedAtMs: Long = System.currentTimeMillis(),
    val expiresAtMs: Long = 0L,
    val originLocation: String = "",
    val targetMode: String = "all",
    val targetState: String = "",
    val targetCity: String = "",
    val coveredCities: List<String> = emptyList(),
    val fullScreen: Boolean = false,
    val magnitude: String = ""
) {
    fun isCurrentlyActive(nowMs: Long = System.currentTimeMillis()): Boolean {
        return expiresAtMs > nowMs
    }

    fun shouldFlashFullScreen(): Boolean {
        if (fullScreen) return true
        val sevLow = severity.trim().lowercase()
        val hay = "$title $description $severity".lowercase()
        return sevLow == "extreme" ||
            hay.contains("red warning") ||
            hay.contains("red alert") ||
            hay.contains("red-warning") ||
            hay.contains("extremely heavy")
    }
}

data class HourlyWeather(
    val timeLabel: String,
    val tempC: Double,
    val rainChancePct: Int,
    val condition: String
)

data class DailyWeather(
    val dateLabel: String,
    val minC: Double,
    val maxC: Double,
    val rainChancePct: Int,
    val windMaxKmh: Double,
    val uvMax: Double,
    val condition: String,
    val sunrise: String,
    val sunset: String
)

data class WeatherReport(
    val tempC: Double,
    val feelsLikeC: Double,
    val windKmh: Double,
    val humidityPct: Int,
    val pressureHpa: Double,
    val uvIndex: Double,
    val rainChanceNowPct: Int,
    val condition: String,
    val advisoryText: String,
    val isAdvisoryAlert: Boolean,
    val sunrise: String,
    val sunset: String,
    val forecastSummary: String,
    val hourly: List<HourlyWeather> = emptyList(),
    val daily: List<DailyWeather> = emptyList()
)

object IndiaRegions {
    val STATE_CITIES_MAP: Map<String, List<String>> = linkedMapOf(
        "Uttar Pradesh" to listOf("Agra", "Aligarh", "Ambedkar Nagar", "Amethi", "Amroha", "Auraiya", "Ayodhya", "Azamgarh", "Baghpat", "Bahraich", "Ballia", "Balrampur", "Banda", "Barabanki", "Bareilly", "Basti", "Bhadohi", "Bijnor", "Budaun", "Bulandshahr", "Chandauli", "Chitrakoot", "Deoria", "Etah", "Etawah", "Farrukhabad", "Fatehpur", "Firozabad", "Gautam Buddha Nagar", "Noida", "Greater Noida", "Ghaziabad", "Ghazipur", "Gonda", "Gorakhpur", "Hamirpur", "Hapur", "Hardoi", "Hathras", "Jalaun", "Jaunpur", "Jhansi", "Kannauj", "Kanpur Dehat", "Kanpur Nagar", "Kanpur", "Kasganj", "Kaushambi", "Kheri", "Lakhimpur Kheri", "Kushinagar", "Lalitpur", "Lucknow", "Maharajganj", "Mahoba", "Mainpuri", "Mathura", "Mau", "Meerut", "Mirzapur", "Moradabad", "Muzaffarnagar", "Pilibhit", "Pratapgarh", "Prayagraj", "Raebareli", "Rampur", "Saharanpur", "Sambhal", "Sant Kabir Nagar", "Shahjahanpur", "Shamli", "Shravasti", "Siddharthnagar", "Sitapur", "Sonbhadra", "Sultanpur", "Unnao", "Varanasi"),
        "Bihar" to listOf("Araria", "Arwal", "Aurangabad", "Banka", "Begusarai", "Bhagalpur", "Bhojpur", "Ara", "Buxar", "Darbhanga", "East Champaran", "Motihari", "Gaya", "Gopalganj", "Jamui", "Jehanabad", "Kaimur", "Bhabua", "Katihar", "Khagaria", "Kishanganj", "Lakhisarai", "Madhepura", "Madhubani", "Munger", "Muzaffarpur", "Nalanda", "Bihar Sharif", "Nawada", "Patna", "Purnia", "Rohtas", "Sasaram", "Saharsa", "Samastipur", "Saran", "Chhapra", "Sheikhpura", "Sheohar", "Sitamarhi", "Siwan", "Supaul", "Vaishali", "Hajipur", "West Champaran", "Bettiah"),
        "Maharashtra" to listOf("Ahmednagar", "Ahilyanagar", "Akola", "Amravati", "Aurangabad", "Chhatrapati Sambhajinagar", "Beed", "Bhandara", "Buldhana", "Chandrapur", "Dhule", "Gadchiroli", "Gondia", "Hingoli", "Jalgaon", "Jalna", "Kolhapur", "Latur", "Mumbai City", "Mumbai Suburban", "Mumbai", "Navi Mumbai", "Nagpur", "Nanded", "Nandurbar", "Nashik", "Osmanabad", "Dharashiv", "Palghar", "Vasai-Virar", "Parbhani", "Pune", "Pimpri-Chinchwad", "Raigad", "Alibag", "Panvel", "Ratnagiri", "Sangli", "Satara", "Sindhudurg", "Solapur", "Thane", "Kalyan-Dombivli", "Ulhasnagar", "Wardha", "Washim", "Yavatmal"),
        "Madhya Pradesh" to listOf("Agar Malwa", "Alirajpur", "Anuppur", "Ashoknagar", "Balaghat", "Barwani", "Betul", "Bhind", "Bhopal", "Burhanpur", "Chhatarpur", "Chhindwara", "Damoh", "Datia", "Dewas", "Dhar", "Dindori", "Guna", "Gwalior", "Harda", "Hoshangabad", "Narmadapuram", "Indore", "Jabalpur", "Jhabua", "Katni", "Khandwa", "Khargone", "Maihar", "Mandla", "Mandsaur", "Mauganj", "Morena", "Narsinghpur", "Neemuch", "Niwari", "Pandhurna", "Panna", "Raisen", "Rajgarh", "Ratlam", "Rewa", "Sagar", "Satna", "Sehore", "Seoni", "Shahdol", "Shajapur", "Sheopur", "Shivpuri", "Sidhi", "Singrauli", "Tikamgarh", "Ujjain", "Umaria", "Vidisha"),
        "Rajasthan" to listOf("Ajmer", "Alwar", "Anupgarh", "Balotra", "Banswara", "Baran", "Barmer", "Beawar", "Bharatpur", "Bhilwara", "Bikaner", "Bundi", "Chittorgarh", "Churu", "Dausa", "Deeg", "Dholpur", "Didwana-Kuchaman", "Dudu", "Dungarpur", "Gangapur City", "Hanumangarh", "Jaipur", "Jaipur Rural", "Jaisalmer", "Jalore", "Jhalawar", "Jhunjhunu", "Jodhpur", "Jodhpur Rural", "Karauli", "Kekri", "Khairthal-Tijara", "Kota", "Kotputli-Behror", "Nagaur", "Neem Ka Thana", "Pali", "Phalodi", "Pratapgarh", "Rajsamand", "Salumbar", "Sanchore", "Sawai Madhopur", "Shahpura", "Sikar", "Sirohi", "Sri Ganganagar", "Tonk", "Udaipur"),
        "Gujarat" to listOf("Ahmedabad", "Amreli", "Anand", "Aravalli", "Banaskantha", "Palanpur", "Bharuch", "Bhavnagar", "Botad", "Chhota Udaipur", "Dahod", "Dang", "Devbhoomi Dwarka", "Dwarka", "Gandhinagar", "Gir Somnath", "Veraval", "Jamnagar", "Junagadh", "Kheda", "Nadiad", "Kutch", "Bhuj", "Mahisagar", "Mehsana", "Morbi", "Narmada", "Navsari", "Panchmahal", "Godhra", "Patan", "Porbandar", "Rajkot", "Sabarkantha", "Himmatnagar", "Surat", "Surendranagar", "Tapi", "Vyara", "Vadodara", "Valsad", "Vapi"),
        "West Bengal" to listOf("Alipurduar", "Bankura", "Birbhum", "Suri", "Cooch Behar", "Dakshin Dinajpur", "Balurghat", "Darjeeling", "Siliguri", "Hooghly", "Chinsurah", "Howrah", "Jalpaiguri", "Jhargram", "Kalimpong", "Kolkata", "Malda", "Murshidabad", "Baharampur", "Nadia", "Krishnanagar", "North 24 Parganas", "Barasat", "Bidhannagar", "Paschim Bardhaman", "Asansol", "Durgapur", "Paschim Medinipur", "Kharagpur", "Midnapore", "Purba Bardhaman", "Bardhaman", "Purba Medinipur", "Tamluk", "Haldia", "Purulia", "South 24 Parganas", "Baruipur", "Uttar Dinajpur", "Raiganj"),
        "Tamil Nadu" to listOf("Ariyalur", "Chengalpattu", "Chennai", "Coimbatore", "Cuddalore", "Dharmapuri", "Dindigul", "Erode", "Kallakurichi", "Kanchipuram", "Kanyakumari", "Nagercoil", "Karur", "Krishnagiri", "Hosur", "Madurai", "Mayiladuthurai", "Nagapattinam", "Namakkal", "Nilgiris", "Ooty", "Perambalur", "Pudukkottai", "Ramanathapuram", "Ranipet", "Salem", "Sivaganga", "Tenkasi", "Thanjavur", "Theni", "Thoothukudi", "Tiruchirappalli", "Tirunelveli", "Tirupathur", "Tiruppur", "Tiruvallur", "Tiruvannamalai", "Tiruvarur", "Vellore", "Viluppuram", "Virudhunagar"),
        "Karnataka" to listOf("Bagalkot", "Ballari", "Belagavi", "Bengaluru Rural", "Bengaluru Urban", "Bengaluru", "Bidar", "Chamarajanagar", "Chikkaballapur", "Chikkamagaluru", "Chitradurga", "Dakshina Kannada", "Mangaluru", "Davanagere", "Dharwad", "Hubballi", "Gadag", "Hassan", "Haveri", "Kalaburagi", "Kodagu", "Madikeri", "Kolar", "Koppal", "Mandya", "Mysuru", "Raichur", "Ramanagara", "Shivamogga", "Tumakuru", "Udupi", "Uttara Kannada", "Karwar", "Vijayanagara", "Vijayapura", "Yadgir"),
        "Telangana" to listOf("Adilabad", "Bhadradri Kothagudem", "Hanumakonda", "Hyderabad", "Jagtial", "Jangaon", "Jayashankar Bhupalpally", "Jogulamba Gadwal", "Kamareddy", "Karimnagar", "Khammam", "Kumuram Bheem Asifabad", "Mahabubabad", "Mahabubnagar", "Mancherial", "Medak", "Medchal-Malkajgiri", "Mulugu", "Nagarkurnool", "Nalgonda", "Narayanpet", "Nirmal", "Nizamabad", "Peddapalli", "Rajanna Sircilla", "Rangareddy", "Sangareddy", "Siddipet", "Suryapet", "Vikarabad", "Wanaparthy", "Warangal", "Yadadri Bhuvanagiri"),
        "Andhra Pradesh" to listOf("Alluri Sitharama Raju", "Anakapalli", "Anantapur", "Annamayya", "Bapatla", "Chittoor", "Dr. B.R. Ambedkar Konaseema", "East Godavari", "Rajahmundry", "Eluru", "Guntur", "Kakinada", "Krishna", "Machilipatnam", "Kurnool", "Nandyal", "Nellore", "NTR", "Vijayawada", "Palnadu", "Parvathipuram Manyam", "Prakasam", "Ongole", "Sri Sathya Sai", "Srikakulam", "Tirupati", "Visakhapatnam", "Vizianagaram", "West Godavari", "Bhimavaram", "YSR Kadapa", "Kadapa"),
        "Odisha" to listOf("Angul", "Balangir", "Balasore", "Bargarh", "Bhadrak", "Boudh", "Cuttack", "Deogarh", "Dhenkanal", "Gajapati", "Ganjam", "Berhampur", "Jagatsinghpur", "Paradip", "Jajpur", "Jharsuguda", "Kalahandi", "Bhawanipatna", "Kandhamal", "Phulbani", "Kendrapara", "Kendujhar", "Khordha", "Bhubaneswar", "Koraput", "Malkangiri", "Mayurbhanj", "Baripada", "Nabarangpur", "Nayagarh", "Nuapada", "Puri", "Rayagada", "Sambalpur", "Subarnapur", "Sundargarh", "Rourkela"),
        "Assam" to listOf("Bajali", "Baksa", "Barpeta", "Biswanath", "Bongaigaon", "Cachar", "Silchar", "Charaideo", "Chirang", "Darrang", "Mangaldoi", "Dhemaji", "Dhubri", "Dibrugarh", "Dima Hasao", "Haflong", "Goalpara", "Golaghat", "Hailakandi", "Hojai", "Jorhat", "Kamrup", "Kamrup Metropolitan", "Guwahati", "Karbi Anglong", "Diphu", "Karimganj", "Kokrajhar", "Lakhimpur", "Majuli", "Morigaon", "Nagaon", "Nalbari", "Sivasagar", "Sonitpur", "Tezpur", "South Salmara-Mankachar", "Tamulpur", "Tinsukia", "Udalguri", "West Karbi Anglong"),
        "Jharkhand" to listOf("Bokaro", "Chatra", "Deoghar", "Dhanbad", "Dumka", "East Singhbhum", "Jamshedpur", "Garhwa", "Giridih", "Godda", "Gumla", "Hazaribagh", "Jamtara", "Khunti", "Koderma", "Latehar", "Lohardaga", "Pakur", "Palamu", "Medininagar", "Ramgarh", "Ranchi", "Sahebganj", "Seraikela Kharsawan", "Simdega", "West Singhbhum", "Chaibasa"),
        "Chhattisgarh" to listOf("Balod", "Baloda Bazar", "Balrampur", "Bastar", "Jagdalpur", "Bemetara", "Bijapur", "Bilaspur", "Dantewada", "Dhamtari", "Durg", "Bhilai", "Gariaband", "Gaurela-Pendra-Marwahi", "Janjgir-Champa", "Jashpur", "Kabirdham", "Kawardha", "Kanker", "Khairagarh-Chhuikhadan-Gandai", "Kondagaon", "Korba", "Korea", "Mahasamund", "Manendragarh-Chirmiri-Bharatpur", "Mohla-Manpur-Ambagarh Chowki", "Mungeli", "Narayanpur", "Raigarh", "Raipur", "Rajnandgaon", "Sakti", "Sarangarh-Bilaigarh", "Sukma", "Surajpur", "Surguja", "Ambikapur"),
        "Punjab" to listOf("Amritsar", "Barnala", "Bathinda", "Faridkot", "Fatehgarh Sahib", "Fazilka", "Ferozepur", "Gurdaspur", "Hoshiarpur", "Jalandhar", "Kapurthala", "Ludhiana", "Malerkotla", "Mansa", "Moga", "Pathankot", "Patiala", "Rupnagar", "Sahibzada Ajit Singh Nagar", "Mohali", "Sangrur", "Shaheed Bhagat Singh Nagar", "Nawanshahr", "Sri Muktsar Sahib", "Tarn Taran"),
        "Haryana" to listOf("Ambala", "Bhiwani", "Charkhi Dadri", "Faridabad", "Fatehabad", "Gurugram", "Hisar", "Jhajjar", "Jind", "Kaithal", "Karnal", "Kurukshetra", "Mahendragarh", "Narnaul", "Nuh", "Palwal", "Panchkula", "Panipat", "Rewari", "Rohtak", "Sirsa", "Sonipat", "Yamunanagar"),
        "Kerala" to listOf("Alappuzha", "Ernakulam", "Kochi", "Idukki", "Kannur", "Kasaragod", "Kollam", "Kottayam", "Kozhikode", "Malappuram", "Palakkad", "Pathanamthitta", "Thiruvananthapuram", "Thrissur", "Wayanad"),
        "Uttarakhand" to listOf("Almora", "Bageshwar", "Chamoli", "Joshimath", "Champawat", "Dehradun", "Rishikesh", "Mussoorie", "Haridwar", "Roorkee", "Nainital", "Haldwani", "Pauri Garhwal", "Pithoragarh", "Rudraprayag", "Tehri Garhwal", "Udham Singh Nagar", "Rudrapur", "Kashipur", "Uttarkashi"),
        "Himachal Pradesh" to listOf("Bilaspur", "Chamba", "Dalhousie", "Hamirpur", "Kangra", "Dharamshala", "Palampur", "Kinnaur", "Kullu", "Manali", "Lahaul and Spiti", "Keylong", "Mandi", "Shimla", "Sirmaur", "Nahan", "Solan", "Baddi", "Una"),
        "Jammu and Kashmir" to listOf("Anantnag", "Pahalgam", "Bandipora", "Baramulla", "Gulmarg", "Sopore", "Budgam", "Doda", "Ganderbal", "Jammu", "Kathua", "Kishtwar", "Kulgam", "Kupwara", "Poonch", "Pulwama", "Rajouri", "Ramban", "Reasi", "Katra", "Samba", "Shopian", "Srinagar", "Udhampur"),
        "Delhi" to listOf("Central Delhi", "East Delhi", "New Delhi", "Delhi", "North Delhi", "North East Delhi", "North West Delhi", "Rohini", "Shahdara", "South Delhi", "Saket", "South East Delhi", "South West Delhi", "Dwarka", "West Delhi", "Karol Bagh", "Narela"),
        "Arunachal Pradesh" to listOf("Anjaw", "Bichom", "Changlang", "Dibang Valley", "East Kameng", "East Siang", "Pasighat", "Itanagar", "Kamle", "Keyi Panyor", "Kra Daadi", "Kurung Kumey", "Lepa Rada", "Lohit", "Tezu", "Longding", "Lower Dibang Valley", "Roing", "Lower Siang", "Lower Subansiri", "Ziro", "Namsai", "Pakke-Kessang", "Papum Pare", "Yupia", "Shi Yomi", "Siang", "Tawang", "Tirap", "Upper Siang", "Upper Subansiri", "West Kameng", "Bomdila", "West Siang", "Aalo"),
        "Manipur" to listOf("Bishnupur", "Chandel", "Churachandpur", "Imphal East", "Imphal West", "Imphal", "Jiribam", "Kakching", "Kamjong", "Kangpokpi", "Noney", "Pherzawl", "Senapati", "Tamenglong", "Tengnoupal", "Thoubal", "Ukhrul"),
        "Meghalaya" to listOf("East Garo Hills", "Williamnagar", "East Jaintia Hills", "Khliehriat", "East Khasi Hills", "Shillong", "Cherrapunji", "Eastern West Khasi Hills", "North Garo Hills", "Resubelpara", "Ri-Bhoi", "Nongpoh", "South Garo Hills", "Baghmara", "South West Garo Hills", "Ampati", "South West Khasi Hills", "Mawkyrwat", "West Garo Hills", "Tura", "West Jaintia Hills", "Jowai", "West Khasi Hills", "Nongstoin"),
        "Mizoram" to listOf("Aizawl", "Champhai", "Hnahthial", "Khawzawl", "Kolasib", "Lawngtlai", "Lunglei", "Mamit", "Saiha", "Saitual", "Serchhip"),
        "Nagaland" to listOf("Chumoukedima", "Dimapur", "Kiphire", "Kohima", "Longleng", "Meluri", "Mokokchung", "Mon", "Niuland", "Noklak", "Peren", "Phek", "Shamator", "Tseminyu", "Tuensang", "Wokha", "Zunheboto"),
        "Tripura" to listOf("Dhalai", "Ambassa", "Gomati", "Udaipur", "Khowai", "North Tripura", "Dharmanagar", "Sepahijala", "Bishramganj", "South Tripura", "Belonia", "Unakoti", "Kailashahar", "West Tripura", "Agartala"),
        "Sikkim" to listOf("Gangtok", "Gyalshing", "Pelling", "Mangan", "Namchi", "Pakyong", "Soreng"),
        "Goa" to listOf("North Goa", "Panaji", "Mapusa", "South Goa", "Margao", "Vasco da Gama", "Ponda"),
        "Ladakh" to listOf("Leh", "Kargil", "Diskit", "Drass", "Nyoma", "Padum"),
        "Andaman and Nicobar Islands" to listOf("Nicobar", "Car Nicobar", "Campbell Bay", "North and Middle Andaman", "Mayabunder", "Diglipur", "South Andaman", "Port Blair", "Sri Vijaya Puram"),
        "Chandigarh" to listOf("Chandigarh"),
        "Dadra and Nagar Haveli and Daman and Diu" to listOf("Dadra and Nagar Haveli", "Silvassa", "Daman", "Diu"),
        "Lakshadweep" to listOf("Lakshadweep", "Kavaratti", "Agatti", "Minicoy", "Andrott"),
        "Puducherry" to listOf("Puducherry", "Karaikal", "Mahe", "Yanam")
    )

    val STATES_AND_UTS = listOf("All India") + STATE_CITIES_MAP.keys.toList()

    private val GEO_LOOKUP = mapOf(
        "andhra pradesh" to (15.9129 to 79.7400),
        "arunachal pradesh" to (28.2180 to 94.7278),
        "assam" to (26.2006 to 92.9376),
        "bihar" to (25.0961 to 85.3131),
        "chhattisgarh" to (21.2787 to 81.8661),
        "goa" to (15.2993 to 74.1240),
        "gujarat" to (22.2587 to 71.1924),
        "haryana" to (29.0588 to 76.0856),
        "himachal pradesh" to (31.1048 to 77.1734),
        "jharkhand" to (23.6102 to 85.2799),
        "karnataka" to (15.3173 to 75.7139),
        "kerala" to (10.8505 to 76.2711),
        "madhya pradesh" to (22.9734 to 78.6569),
        "maharashtra" to (19.7515 to 75.7139),
        "manipur" to (24.6637 to 93.9063),
        "meghalaya" to (25.4670 to 91.3662),
        "mizoram" to (23.1645 to 92.9376),
        "nagaland" to (26.1584 to 94.5624),
        "odisha" to (20.9517 to 85.0985),
        "punjab" to (31.1471 to 75.3412),
        "rajasthan" to (27.0238 to 74.2179),
        "sikkim" to (27.5330 to 88.5122),
        "tamil nadu" to (11.1271 to 78.6569),
        "telangana" to (18.1124 to 79.0193),
        "tripura" to (23.9408 to 91.9882),
        "uttar pradesh" to (26.8467 to 80.9462),
        "uttarakhand" to (30.0668 to 79.0193),
        "west bengal" to (22.9868 to 87.8550),
        "andaman" to (11.7401 to 92.6586),
        "chandigarh" to (30.7333 to 76.7794),
        "delhi" to (28.6139 to 77.2090),
        "new delhi" to (28.6139 to 77.2090),
        "jammu" to (32.7266 to 74.8570),
        "kashmir" to (34.0837 to 74.7973),
        "jammu and kashmir" to (33.7782 to 76.5762),
        "ladakh" to (34.1526 to 77.5771),
        "lakshadweep" to (10.5667 to 72.6417),
        "puducherry" to (11.9416 to 79.8083),
        "lucknow" to (26.8467 to 80.9462),
        "mumbai" to (19.0760 to 72.8777),
        "kolkata" to (22.5726 to 88.3639),
        "chennai" to (13.0827 to 80.2707),
        "bengaluru" to (12.9716 to 77.5946),
        "hyderabad" to (17.3850 to 78.4867),
        "ahmedabad" to (23.0225 to 72.5714),
        "jaipur" to (26.9124 to 75.7873),
        "patna" to (25.5941 to 85.1376),
        "bhopal" to (23.2599 to 77.4126),
        "guwahati" to (26.1445 to 91.7362),
        "bhubaneswar" to (20.2961 to 85.8245),
        "dehradun" to (30.3165 to 78.0322),
        "shimla" to (31.1048 to 77.1734),
        "srinagar" to (34.0837 to 74.7973),
        "pune" to (18.5204 to 73.8567),
        "surat" to (21.1702 to 72.8311),
        "kanpur" to (26.4499 to 80.3319),
        "varanasi" to (25.3176 to 82.9739),
        "prayagraj" to (25.4358 to 81.8463),
        "gorakhpur" to (26.7606 to 83.3732),
        "agra" to (27.1767 to 78.0081),
        "noida" to (28.5355 to 77.3910),
        "ghaziabad" to (28.6692 to 77.4538),
        "meerut" to (28.9845 to 77.7064),
        "ayodhya" to (26.7922 to 82.1998),
        "visakhapatnam" to (17.6868 to 83.2185),
        "kochi" to (9.9312 to 76.2673),
        "nagpur" to (21.1458 to 79.0882),
        "indore" to (22.7196 to 75.8577)
    )

    fun guessCoordinates(text: String): Pair<Double, Double>? {
        val lower = text.lowercase().trim()
        if (lower.isBlank()) return null
        for ((k, coords) in GEO_LOOKUP) {
            if (lower.contains(k)) return coords
        }
        for ((stName, cities) in STATE_CITIES_MAP) {
            if (cities.any { lower.contains(it.lowercase()) }) {
                return GEO_LOOKUP[stName.lowercase()]
            }
        }
        return null
    }

    fun findStateForCity(city: String): String {
        val cLow = city.trim().lowercase()
        if (cLow.isBlank()) return ""
        for ((st, cities) in STATE_CITIES_MAP) {
            if (cities.any { it.equals(cLow, ignoreCase = true) }) return st
        }
        return ""
    }

    fun matchesAlertForUser(
        targetMode: String,
        targetState: String,
        targetCity: String,
        coveredCities: List<String>,
        affectedAreas: String,
        targetLat: Double,
        targetLon: Double,
        radiusKm: Double,
        userState: String,
        userCity: String,
        hasUserCoords: Boolean,
        userLat: Double,
        userLon: Double,
        distanceKmFn: (Double, Double, Double, Double) -> Double
    ): Boolean {
        val mode = targetMode.trim().lowercase()
        val uState = userState.trim().lowercase()
        val uCity = userCity.trim().lowercase()
        val tState = targetState.trim().lowercase()
        val tCity = targetCity.trim().lowercase()
        val areasLow = affectedAreas.trim().lowercase()

        // 1. All-India broadcast or user subscribed to "All India"
        if (mode == "all" || uState == "all india") return true

        // 2. Statewide alert: matches user's State OR any city in that State's coveredCities list
        if (mode == "state") {
            val inferredUserState = if (uState.isNotBlank() && uState != "gps only") uState else findStateForCity(uCity).lowercase()
            val stateMatches = tState.isNotBlank() && (
                inferredUserState == tState ||
                inferredUserState.contains(tState) ||
                tState.contains(inferredUserState)
            )
            val stateCities = if (coveredCities.isNotEmpty()) coveredCities else {
                STATE_CITIES_MAP.entries.firstOrNull { it.key.equals(tState, true) }?.value ?: emptyList()
            }
            val cityInState = uCity.isNotBlank() && stateCities.any { it.equals(uCity, ignoreCase = true) }
            if (stateMatches || cityInState) return true
            if (hasUserCoords && radiusKm > 0.0 && targetLat != 0.0 && targetLon != 0.0) {
                return distanceKmFn(userLat, userLon, targetLat, targetLon) <= radiusKm
            }
            return false
        }

        // 3. City-wise alert: matches user's City OR GPS inside city radius
        if (mode == "city") {
            val cityMatches = uCity.isNotBlank() && (
                (tCity.isNotBlank() && (uCity.contains(tCity) || tCity.contains(uCity))) ||
                (areasLow.isNotBlank() && areasLow.contains(uCity))
            )
            if (cityMatches) return true
            if (hasUserCoords && radiusKm > 0.0 && targetLat != 0.0 && targetLon != 0.0) {
                return distanceKmFn(userLat, userLon, targetLat, targetLon) <= radiusKm
            }
            return false
        }

        // 4. Geo-radius alert: GPS radius check on mobile, plus manual State/City text fallback for GPS-less TVs
        if (hasUserCoords && radiusKm > 0.0 && targetLat != 0.0 && targetLon != 0.0) {
            if (distanceKmFn(userLat, userLon, targetLat, targetLon) <= radiusKm) return true
        }
        if (uCity.isNotBlank() && areasLow.contains(uCity)) return true
        if (uState.isNotBlank() && uState != "gps only" && areasLow.contains(uState)) return true
        return false
    }
}

object DisasterCatalog {
    val ALL_TYPES = listOf(
        "All", "Earthquake", "Heavy Rain", "Cyclone", "Flood", "Heat Wave",
        "Snowfall", "Landslide", "Cold Wave / Fog", "Thunderstorm", "Tsunami", "General Crisis"
    )

    fun detectCategory(text: String): String {
        val lower = text.lowercase()
        return when {
            lower.contains("earthquake") || lower.contains("seismic") || lower.contains("quake") -> "Earthquake"
            lower.contains("cyclone") || lower.contains("storm surge") -> "Cyclone"
            lower.contains("flood") || lower.contains("inundation") -> "Flood"
            lower.contains("rain") || lower.contains("rainfall") || lower.contains("cloudburst") -> "Heavy Rain"
            lower.contains("heat") -> "Heat Wave"
            lower.contains("snow") || lower.contains("avalanche") -> "Snowfall"
            lower.contains("landslide") || lower.contains("mudslide") -> "Landslide"
            lower.contains("cold") || lower.contains("fog") -> "Cold Wave / Fog"
            lower.contains("thunder") || lower.contains("lightning") || lower.contains("squall") -> "Thunderstorm"
            lower.contains("tsunami") -> "Tsunami"
            else -> "General Crisis"
        }
    }

    data class EarthquakeCopy(
        val title: String,
        val magnitudeSummary: String,
        val safetyInstruction: String,
        val fullMessage: String,
        val severity: String,
        val magFormatted: String
    )

    fun extractMagnitude(rawMag: String, title: String = "", message: String = ""): Double? {
        val direct = rawMag.replace(Regex("[^0-9.]"), "").toDoubleOrNull()
        if (direct != null && direct in 0.5..10.0) return direct
        val hay = "$title $message"
        val rx = Regex("""(?:magnitude(?:\s+of)?\s*(?:m\s*)?|\bm\s*)(\d+(?:\.\d+)?)""", RegexOption.IGNORE_CASE)
        val found = rx.find(hay)?.groupValues?.getOrNull(1)?.toDoubleOrNull()
        return if (found != null && found in 0.5..10.0) found else null
    }

    fun earthquakeCopy(mag: Double): EarthquakeCopy {
        val mStr = String.format(java.util.Locale.US, "%.1f", mag)
        return when {
            mag < 4.0 -> {
                val summary = "Mild tremors detected in your area with a magnitude of M $mStr."
                val instr = "No damage is expected. Stay calm and continue your normal activities."
                EarthquakeCopy(
                    title = "Earthquake Warning",
                    magnitudeSummary = summary,
                    safetyInstruction = instr,
                    fullMessage = "$summary $instr",
                    severity = "Low",
                    magFormatted = mStr
                )
            }
            mag < 5.0 -> {
                val summary = "Moderate shaking of magnitude M $mStr reported nearby."
                val instr = "Stay away from windows, glass, and heavy objects that could fall. Be prepared for aftershocks."
                EarthquakeCopy(
                    title = "Earthquake Warning",
                    magnitudeSummary = summary,
                    safetyInstruction = instr,
                    fullMessage = "$summary $instr",
                    severity = "Moderate",
                    magFormatted = mStr
                )
            }
            else -> {
                val summary = "Strong earthquake of magnitude M $mStr detected!"
                val instr = "DROP, COVER, and HOLD ON immediately. Move to an open area away from buildings, trees, and power lines once shaking stops."
                EarthquakeCopy(
                    title = "Earthquake Warning",
                    magnitudeSummary = summary,
                    safetyInstruction = instr,
                    fullMessage = "$summary $instr",
                    severity = "Extreme",
                    magFormatted = mStr
                )
            }
        }
    }

    fun safetyTip(disasterType: String, langCode: String): String {
        val t = disasterType.lowercase()
        if (langCode == "hi") {
            return when {
                t.contains("earthquake") -> "तुरंत झुकें, मजबूत मेज के नीचे छुपें और पकड़ कर रखें। खिड़कियों और लिफ्ट से दूर रहें।"
                t.contains("cyclone") -> "घर के अंदर सुरक्षित स्थान पर रहें, बिजली के उपकरण बंद करें और IMD मौसम चेतावनी का पालन करें।"
                t.contains("flood") -> "ऊँचे स्थान पर जाएं, बहते पानी में न चलें और आधिकारिक मौसम एडवाइजरी का पालन करें।"
                t.contains("rain") -> "जलभराव वाले रास्तों और निचले इलाकों से दूर रहें। IMD मौसम एडवाइजरी का पालन करें।"
                t.contains("thunder") || t.contains("lightning") -> "घर के अंदर सुरक्षित रहें, पेड़ों और खुले मैदान से दूर रहें। IMD मौसम चेतावनी का पालन करें।"
                t.contains("wind") -> "खुले इलाकों और ढीली वस्तुओं से दूर रहें। IMD मौसम चेतावनी का पालन करें।"
                t.contains("heat") -> "दोपहर में धूप से बचें, पर्याप्त पानी/ORS पिएं और मौसम एडवाइजरी का पालन करें।"
                t.contains("snow") -> "अनावश्यक पहाड़ी यात्रा से बचें, गर्म कपड़े रखें और मौसम एडवाइजरी का पालन करें।"
                t.contains("landslide") -> "पहाड़ी ढलानों और घाटी रास्तों से तुरंत सुरक्षित समतल स्थान पर जाएं।"
                t.contains("cold") || t.contains("fog") -> "कोहरे में धीरे चलाएं, फॉग लाइट का उपयोग करें, गर्म रहें और मौसम एडवाइजरी का पालन करें।"
                t.contains("tsunami") -> "तुरंत समुद्र तट से दूर ऊँचे स्थान पर जाएं।"
                else -> "शांत रहें, सुरक्षित स्थान पर रहें और IMD / स्थानीय प्रशासन की एडवाइजरी का पालन करें। हेल्पलाइन: 112"
            }
        }
        return when {
            t.contains("earthquake") -> "DROP, COVER, and HOLD ON immediately. Move to an open area away from buildings, trees, and power lines once shaking stops."
            t.contains("cyclone") -> "Stay indoors away from windows, unplug electronics, and follow official IMD cyclone advisories."
            t.contains("flood") -> "Move to higher ground immediately. Never walk or drive through floodwater and follow local advisories."
            t.contains("rain") -> "Avoid waterlogged roads and low-lying zones. Follow official IMD weather advisories."
            t.contains("thunder") || t.contains("lightning") -> "Stay indoors away from open fields, trees, and electrical poles. Follow official weather advisories."
            t.contains("wind") -> "Stay indoors, secure loose objects, and avoid trees or weak structures. Follow official weather advisories."
            t.contains("heat") -> "Avoid peak sun (12 PM – 4 PM), stay hydrated with water/ORS, wear light cotton, and follow heatwave advisories."
            t.contains("snow") -> "Avoid unnecessary hill travel, keep warm supplies ready, and follow official weather advisories."
            t.contains("landslide") -> "Move away from steep slopes and hill highways immediately to stable ground."
            t.contains("cold") || t.contains("fog") -> "Drive slowly with fog lights, avoid night travel, wear warm layers, and follow official weather advisories."
            t.contains("tsunami") -> "Evacuate coastal belts immediately and move to higher elevation."
            else -> "Follow official IMD weather advisory and local authority safety instructions. Emergency Helpline: 112."
        }
    }
}
