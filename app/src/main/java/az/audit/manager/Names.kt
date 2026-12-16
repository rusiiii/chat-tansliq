package az.audit.manager

import java.util.Locale

/**
 * Profildəki ad/soyaddan cinsi TƏXMİN edir (Instagram cins məlumatı vermir).
 * Yalnız tanınan ad və ya -ova/-eva/-ov/-ev kimi soyad şəkilçisi varsa nəticə verir, əks halda null.
 */
object Names {
    private val female = setOf(
        "aysel", "aynur", "aysen", "aysu", "aysun", "ayten", "aygun", "aygul", "ayla", "ayse",
        "nigar", "nermin", "narmin", "nargiz", "nurlana", "nurana", "nurane", "nubar",
        "gunel", "gulnar", "gulsen", "gulshan", "gulnara", "gunay", "gulay", "gular", "gulara",
        "sevinc", "sevil", "sevda", "sevgi", "sevinj", "sabina", "sebine", "samira", "semire",
        "leyla", "leman", "lale", "lamiye", "laman", "ulviyye", "ulduz", "zehra", "zahra", "zohre",
        "zeyneb", "zeynab", "fatime", "fatma", "fidan", "fide", "xedice", "khadija", "xeyale",
        "konul", "kamala", "kamale", "kemale", "mehriban", "mehri", "menzer", "menzere", "mine",
        "rena", "reyhan", "ravana", "revane", "ruqiyye", "resime", "rasima", "rufet", "ramize",
        "tarana", "terane", "tebriz", "tunzale", "tunzala", "turkan", "turkane", "ilhame", "ilahe",
        "elmira", "elnara", "elnare", "elmire", "elvira", "esmira", "ellada", "emine", "emina",
        "aytac", "aytan", "ayten", "afet", "afet", "arzu", "aysel", "banu", "betul", "cemile",
        "camila", "cavahir", "cahan", "dilara", "dilare", "dilbar", "dunya", "gozel", "gunash",
        "habibe", "hecer", "hacer", "hure", "hure", "inara", "inare", "ilaha", "irade", "jale",
        "jala", "kenul", "kubra", "leyla", "lutfiyye", "madina", "medine", "mehriban", "melek",
        "melike", "meryem", "nese", "nesibe", "nilufer", "nigar", "nuray", "nurcan", "nuriye",
        "ofelya", "pervin", "perviz", "ramila", "sehla", "shebnem", "sebnem", "selma", "semsiye",
        "sevcan", "sibel", "simuzer", "sona", "sultan", "sure", "sebnem", "vusale", "vusala",
        "yaqut", "yagut", "yeter", "yasemen", "zumrud", "zuleyxa", "zulfiye", "zeyneb",
        "elif", "ulker", "maya", "aysun", "nurlana", "gulustan", "nergiz", "sevinc", "ilahe",
        "anna", "maria", "mariya", "olga", "natalia", "natalya", "elena", "yelena", "svetlana",
        "tatyana", "irina", "julia", "yulia", "emma", "sara", "sarah", "lisa", "mary", "anastasia",
        "kristina", "ekaterina", "victoria", "viktoriya", "diana", "alina", "polina", "sofia"
    )

    private val male = setOf(
        "elnur", "elvin", "eldar", "elcin", "elsen", "elshen", "elsad", "elshad", "elmar", "elmir",
        "elman", "emil", "emin", "etibar", "eyvaz", "elchin", "elxan", "elkhan",
        "resad", "rashad", "orxan", "orkhan", "tural", "tunar", "ramin", "ramil", "rauf", "ruslan",
        "rafael", "rafiq", "rehim", "resul", "rasul", "rovsen", "ravshan", "rufat", "ruhin",
        "murad", "mubariz", "muxtar", "mahir", "mammad", "memmed", "mehemmed", "mehmet", "mustafa",
        "nicat", "nijat", "namiq", "natiq", "nihad", "nurlan", "nadir", "nemet", "nofel",
        "kamran", "kamil", "kamal", "kenan", "kerem", "xeyal", "khayal",
        "vusal", "vuqar", "vugar", "vaqif", "vagif", "veli", "vasif", "vidadi", "vahid", "vepa",
        "samir", "semed", "senan", "sahib", "serdar", "sahin", "shahin", "sabuhi", "seymur",
        "anar", "araz", "arif", "adil", "ayaz", "aydin", "agha", "ahmad", "ahmed", "ali", "alisher",
        "ilqar", "ilgar", "ilkin", "ilham", "ismayil", "ismail", "ibrahim", "imran",
        "cavid", "javid", "ceyhun", "jeyhun", "cebrayil", "camal", "cemil",
        "farid", "ferid", "fuad", "famil", "fikret", "fariz", "ferhad", "farhad", "fexri",
        "hasan", "huseyn", "hesen", "hamid", "heydar", "haciaga", "hikmet", "hilal",
        "babek", "behruz", "behram", "bextiyar", "bahadur", "behlul",
        "polad", "qadir", "qenber", "rahib", "tahir", "tofiq", "tofig", "turqut", "teymur", "timur",
        "yusif", "yusuf", "yashar", "yasar", "zaur", "zahid", "zaman", "ziya", "zulfuqar",
        "david", "alex", "alexander", "andrey", "sergey", "dmitry", "ivan", "mike", "john", "james",
        "murat", "ugur", "umid", "umit", "orhan", "emrah", "emre", "tarik", "tarlan", "tariyel",
        "teyyub", "tebriz", "novruz", "nuru", "nusret", "sadiq", "sadig", "sabir", "sarvan", "shamil",
        "samil", "seyid", "sefer", "elekber", "akbar", "eli", "elbrus", "elgun", "elton", "emrah"
    ).minus(setOf("rufet", "tebriz"))

    private val fixes = mapOf(
        'ə' to 'e', 'ı' to 'i', 'ö' to 'o', 'ü' to 'u', 'ş' to 's', 'ç' to 'c', 'ğ' to 'g', 'İ' to 'i'
    )

    /** Bəzəkli yazı (𝒶𝓎𝓈𝓊𝓃), vurğulu hərflər və Azərbaycan hərflərini sadə latın hərflərinə çevirir. */
    private fun ascii(s: String): String {
        val n = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFKD)
        val sb = StringBuilder()
        for (ch in n) {
            if (Character.getType(ch) == Character.NON_SPACING_MARK.toInt()) continue
            sb.append(fixes[ch] ?: fixes[ch.lowercaseChar()] ?: ch)
        }
        return sb.toString().lowercase(Locale.ROOT)
    }

    /** "female", "male" və ya null (təyin edilə bilmədi). */
    fun detect(texts: List<String>): String? {
        var f = 0
        var m = 0
        for (t in texts) {
            for (raw in t.split(Regex("[^\\p{L}]+"))) {
                if (raw.length < 3) continue
                val w = ascii(raw)
                val inF = w in female
                val inM = w in male
                if (inF) f++
                if (inM) m++
                if (!inF && !inM && w.length >= 5) {
                    if (female.any { it.length >= 4 && w.startsWith(it) }) f++
                    if (male.any { it.length >= 4 && w.startsWith(it) }) m++
                }
                if (w.length >= 5) {
                    if (w.endsWith("ova") || w.endsWith("eva") || w.endsWith("qizi") ||
                        w.endsWith("kizi") || w.endsWith("ovna") || w.endsWith("evna")
                    ) f += 2
                    if (w.endsWith("oglu") || w.endsWith("ovich") || w.endsWith("evich") ||
                        w.endsWith("ov") || w.endsWith("ev")
                    ) m += 2
                }
            }
        }
        return when {
            f > m -> "female"
            m > f -> "male"
            else -> null
        }
    }
}
