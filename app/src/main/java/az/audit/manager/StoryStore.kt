package az.audit.manager

import android.content.Context
import android.content.SharedPreferences
import java.io.File

/** Stori bölməsinin siyahısı (fayla yazılır) və parametrləri (yadda saxlanır). */
object StoryStore {
    const val PENDING = 0
    const val DONE = 1
    const val FAIL = 2
    const val SKIP = 3

    class Target(val name: String) {
        var status = PENDING
        var note = ""
        var seen = 0
        var liked = 0
        var commented = 0
    }

    /** LIKE tabı işləyəndə true: parametrlər LIKE tabından oxunur, stori siyahısına toxunulmur. */
    @Volatile var likeMode = false
    @Volatile var lkUsers = 0
    @Volatile var lkSeen = 0
    @Volatile var lkStoryLiked = 0
    @Volatile var lkPostLiked = 0
    @Volatile var lkFails = 0
    private var tmpT: Target? = null
    private val lkDoneSet = HashSet<String>()

    val targets = ArrayList<Target>()
    private val index = HashMap<String, Target>()

    @Volatile var version = 0
    @Volatile var actionFails = 0

    private var prefs: SharedPreferences? = null
    private var file: File? = null
    private var ready = false

    fun init(c: Context) {
        if (ready) return
        val app = c.applicationContext
        prefs = app.getSharedPreferences("story_settings", Context.MODE_PRIVATE)
        file = File(app.filesDir, "stories.tsv")
        load()
        lkDoneSet.addAll(prefs?.getStringSet("lkDone", emptySet()) ?: emptySet())
        smSent.addAll(prefs?.getStringSet("smSent", emptySet()) ?: emptySet())
        ready = true
    }

    private fun load() {
        targets.clear()
        index.clear()
        val f = file ?: return
        if (!f.exists()) return
        f.forEachLine { line ->
            val p = line.split("\t", limit = 6)
            if (p.isNotEmpty() && p[0].isNotBlank() && !index.containsKey(p[0])) {
                val t = Target(p[0])
                t.status = p.getOrNull(1)?.toIntOrNull() ?: 0
                t.seen = p.getOrNull(2)?.toIntOrNull() ?: 0
                t.liked = p.getOrNull(3)?.toIntOrNull() ?: 0
                t.commented = p.getOrNull(4)?.toIntOrNull() ?: 0
                t.note = p.getOrNull(5) ?: ""
                targets.add(t)
                index[t.name] = t
            }
        }
    }

    fun save() {
        val f = file ?: return
        try {
            val tmp = File(f.parentFile, "stories.tmp")
            tmp.bufferedWriter().use { w ->
                for (t in targets) {
                    val note = t.note.replace('\t', ' ').replace('\n', ' ')
                    w.write("${t.name}\t${t.status}\t${t.seen}\t${t.liked}\t${t.commented}\t$note\n")
                }
            }
            tmp.renameTo(f)
        } catch (e: Exception) {
        }
    }

    fun ensure(name: String): Target {
        if (likeMode) {
            val c = tmpT
            if (c != null && c.name == name) return c
            return Target(name).also { tmpT = it }
        }
        val old = index[name]
        if (old != null) return old
        val t = Target(name)
        targets.add(t)
        index[name] = t
        version++
        return t
    }

    /** Yalnız uğurla baxılanlar təkrar işlənmir; keçilən və uğursuzlar yenidən cəhd oluna bilər. */
    fun isDone(name: String): Boolean =
        if (likeMode) name in lkDoneSet else index[name]?.status == DONE

    fun clearLike() {
        lkDoneSet.clear(); lkUsers = 0; lkSeen = 0; lkStoryLiked = 0; lkPostLiked = 0; lkFails = 0
        prefs?.edit()?.remove("lkDone")?.apply()
        version++
    }

    fun addAll(names: List<String>): Int {
        if (likeMode) return 0
        var n = 0
        for (x in names) if (!index.containsKey(x)) { ensure(x); n++ }
        if (n > 0) save()
        return n
    }

    fun finish(name: String, status: Int, note: String) {
        if (likeMode) {
            if (status == DONE || status == SKIP) {
                lkDoneSet.add(name)
                prefs?.edit()?.putStringSet("lkDone", HashSet(lkDoneSet))?.apply()
            }
            version++
            return
        }
        val t = ensure(name)
        t.status = status
        t.note = note
        version++
        save()
    }

    fun bump(name: String?, field: String) {
        if (name == null) return
        if (likeMode) {
            when (field) { "seen" -> lkSeen++; "like" -> lkStoryLiked++ }
            val t = ensure(name)
            when (field) { "seen" -> t.seen++; "like" -> t.liked++ }
            version++
            return
        }
        val t = ensure(name)
        when (field) {
            "seen" -> t.seen++
            "like" -> t.liked++
            "comment" -> t.commented++
        }
        version++
    }

    fun clear() {
        targets.clear()
        index.clear()
        actionFails = 0
        save()
        version++
    }

    val users get() = targets.size
    val doneCount get() = targets.count { it.status == DONE }
    val failCount get() = targets.count { it.status == FAIL }
    val skipCount get() = targets.count { it.status == SKIP }
    val seenTotal get() = targets.sumOf { it.seen }
    val likedTotal get() = targets.sumOf { it.liked }
    val commentedTotal get() = targets.sumOf { it.commented }

    // ---------- parametrlər ----------
    private fun gi(k: String, d: Int) = prefs?.getInt(k, d) ?: d
    private fun si(k: String, v: Int) { prefs?.edit()?.putInt(k, v)?.apply() }
    private fun gs(k: String, d: String) = prefs?.getString(k, d) ?: d
    private fun ss(k: String, v: String) { prefs?.edit()?.putString(k, v)?.apply() }
    private fun gb(k: String, d: Boolean) = prefs?.getBoolean(k, d) ?: d
    private fun sb(k: String, v: Boolean) { prefs?.edit()?.putBoolean(k, v)?.apply() }

    /** "following" | "competitor" | "post" */
    var source: String
        get() = if (likeMode) (if (lkSrc == "comments") "comments" else if (lkSrc == "feed") "feed" else "post") else gs("source", "following")
        set(v) = ss("source", v)
    var competitor: String
        get() = gs("competitor", "")
        set(v) = ss("competitor", v)
    var postLink: String
        get() = if (likeMode) lkLink else gs("postLink", "")
        set(v) = ss("postLink", v)
    var likeComments: Boolean
        get() = if (likeMode) false else gb("likeComments", false)
        set(v) = sb("likeComments", v)
    var commentLikesMax: Int
        get() = gi("commentLikesMax", 30)
        set(v) = si("commentLikesMax", v)
    var storiesAfter: Boolean
        get() = gb("storiesAfter", true)
        set(v) = sb("storiesAfter", v)
    @Volatile var commentLikesTried = 0
    @Volatile var commentLikesOk = 0

    var doLike: Boolean
        get() = if (likeMode) (if (eng) engStories && engLikeStory else lkStories) else gb("doLike", true)
        set(v) = sb("doLike", v)
    var likesPer: Int
        get() = if (likeMode) lkStoryLikes else gi("likesPer", 2)
        set(v) = si("likesPer", v)
    var doComment: Boolean
        get() = if (likeMode) (eng && engStoryCmt) else gb("doComment", false)
        set(v) = sb("doComment", v)
    var comments: String
        get() = gs("comments", "")
        set(v) = ss("comments", v)
    var commentsPer: Int
        get() = gi("commentsPer", 1)
        set(v) = si("commentsPer", v)
    var maxUsers: Int
        get() = if (likeMode) lkMax else gi("maxUsers", 20)
        set(v) = si("maxUsers", v)
    var watchSec: Int
        get() = if (likeMode) (if (eng && engWatch > 0) engWatch else lkWatch) else gi("watchSec", 4)
        set(v) = si("watchSec", v)
    var maxCommentsRun: Int
        get() = gi("maxCommentsRun", 15)
        set(v) = si("maxCommentsRun", v)
    var minDelay: Int
        get() = if (likeMode) lkMin else gi("minDelay", 5)
        set(v) = si("minDelay", v)
    var maxDelay: Int
        get() = if (likeMode) lkMaxD else gi("maxDelay", 12)
        set(v) = si("maxDelay", v)
    // ---------- UNFOLLOW tabı ----------
    @Volatile var dmDone = 0
    @Volatile var dmFail = 0
    @Volatile var dmSkip = 0
    var dmCount: Int
        get() = gi("dmCount", 20); set(v) = si("dmCount", v)
    var dmMin: Int
        get() = gi("dmMin", 5); set(v) = si("dmMin", v)
    var dmMax: Int
        get() = gi("dmMax", 12); set(v) = si("dmMax", v)
    var dmKeep: String
        get() = gs("dmKeep", ""); set(v) = ss("dmKeep", v)
    // ---------- MESAJ GÖNDƏR ----------
    @Volatile var smDone = 0
    @Volatile var smFail = 0
    @Volatile var smSkip = 0
    @Volatile var smActive = false
    var smLink: String
        get() = gs("smLink", ""); set(v) = ss("smLink", v)
    var smSrc: String
        get() = gs("smSrc", "both"); set(v) = ss("smSrc", v)
    // ---- Hashtag / Lokasiya tabı ----
    var tgKind: String get() = gs("tgKind", "tag"); set(v) = ss("tgKind", v)
    var tgText: String get() = gs("tgText", ""); set(v) = ss("tgText", v)
    var tgCount: Int get() = gi("tgCount", 20); set(v) = si("tgCount", v)
    var tgLike: Boolean get() = gb("tgLike", true); set(v) = sb("tgLike", v)
    var tgStory: Boolean get() = gb("tgStory", false); set(v) = sb("tgStory", v)
    var tgFollow: Boolean get() = gb("tgFollow", false); set(v) = sb("tgFollow", v)
    var tgComment: Boolean get() = gb("tgComment", false); set(v) = sb("tgComment", v)
    var tgFlLikers: Boolean get() = gb("tgFlLikers", false); set(v) = sb("tgFlLikers", v)
    var tgFlComm: Boolean get() = gb("tgFlComm", false); set(v) = sb("tgFlComm", v)
    var tgPerPost: Int get() = gi("tgPerPost", 10); set(v) = si("tgPerPost", v)
    var tgMin: Int get() = gi("tgMin", 20); set(v) = si("tgMin", v)
    var tgMax: Int get() = gi("tgMax", 45); set(v) = si("tgMax", v)
    var tgCmLike: Boolean get() = gb("tgCmLike", false); set(v) = sb("tgCmLike", v)
    var tgCmLikes: Int get() = gi("tgCmLikes", 5); set(v) = si("tgCmLikes", v)
    var tgPFollow: Boolean get() = gb("tgPFollow", false); set(v) = sb("tgPFollow", v)
    var tgPStory: Boolean get() = gb("tgPStory", false); set(v) = sb("tgPStory", v)
    var tgPStoryCmt: Boolean get() = gb("tgPStoryCmt", false); set(v) = sb("tgPStoryCmt", v)
    var tgPPost: Boolean get() = gb("tgPPost", false); set(v) = sb("tgPPost", v)
    var tgPPostCmt: Boolean get() = gb("tgPPostCmt", false); set(v) = sb("tgPPostCmt", v)
    var tgPMsg: Boolean get() = gb("tgPMsg", false); set(v) = sb("tgPMsg", v)
    var tgPplMax: Int get() = gi("tgPplMax", 30); set(v) = si("tgPplMax", v)
    var tgOnlyStory: Boolean get() = gb("tgOnlyStory", false); set(v) = sb("tgOnlyStory", v)
    var tgCmLikeCol: Boolean get() = gb("tgCmLikeCol", false); set(v) = sb("tgCmLikeCol", v)
    @Volatile var tgNoStory = 0
    @Volatile var tgCmLiked = 0
    @Volatile var tgPeopleDone = 0
    @Volatile var engStoryCmt = false
    @Volatile var tgPosts = 0
    @Volatile var tgLiked = 0
    @Volatile var tgStories = 0
    @Volatile var tgNames = 0

    // ---- Şərh şablonları (5 ədəd), bütün bölmələr üçün ortaq ----
    fun cmAt(i: Int): String = gs("cm$i", "")
    fun setCmAt(i: Int, v: String) = ss("cm$i", v)
    fun cmList(): List<String> = (1..5).map { cmAt(it).trim() }.filter { it.isNotEmpty() }
    var cmRot: Int
        get() = gi("cmRot", 0); set(v) = si("cmRot", v)
    /** Növbəti şablon (növbə ilə, təkrarlanmasın deyə). */
    fun cmNext(): String? {
        val l = cmList()
        if (l.isEmpty()) return null
        val t = l[Math.floorMod(cmRot, l.size)]
        cmRot = cmRot + 1
        return t
    }
    var cmStoryShared: Boolean
        get() = gb("cmStoryShared", false); set(v) = sb("cmStoryShared", v)
    /** LIKE tabı: bəyənilən postlara (profil postu və ana lent) şərh yaz. */
    var lkCmPost: Boolean
        get() = gb("lkCmPost", false); set(v) = sb("lkCmPost", v)
    /** STORY tabı: hər istifadəçinin storisinə baxdıqdan sonra 1-ci postunu bəyən / şərh yaz. */
    var stpOn: Boolean get() = gb("stpOn", false); set(v) = sb("stpOn", v)
    var stpComment: Boolean get() = gb("stpComment", false); set(v) = sb("stpComment", v)
    var stpPhoto: Boolean get() = gb("stpPhoto", true); set(v) = sb("stpPhoto", v)
    var stpVideo: Boolean get() = gb("stpVideo", true); set(v) = sb("stpVideo", v)
    var stpReel: Boolean get() = gb("stpReel", true); set(v) = sb("stpReel", v)

    /** LIKE tabı: bəyənilən postun altındakı şərhləri də bəyən. */
    var lkCmLike: Boolean get() = gb("lkCmLike", false); set(v) = sb("lkCmLike", v)
    var lkCmLikes: Int get() = gi("lkCmLikes", 3); set(v) = si("lkCmLikes", v)
    @Volatile var lkCmLiked = 0

    // ---------- Story/Like tabının hashtag mənbəyi ayarları (o = "story" | "like") ----------
    fun tcB(o: String, k: String, d: Boolean) = gb("tc_${o}_$k", d)
    fun setTcB(o: String, k: String, v: Boolean) = sb("tc_${o}_$k", v)
    fun tcI(o: String, k: String, d: Int) = gi("tc_${o}_$k", d)
    fun setTcI(o: String, k: String, v: Int) = si("tc_${o}_$k", v)
    fun tcS(o: String, k: String, d: String) = gs("tc_${o}_$k", d)
    fun setTcS(o: String, k: String, v: String) = ss("tc_${o}_$k", v)

    // ---------- Story/Like tabında təsadüfi vaxtlarda follow (key: "story" | "like") ----------
    fun fgOn(k: String) = gb("fgOn_$k", false)
    fun setFgOn(k: String, v: Boolean) = sb("fgOn_$k", v)
    fun fgGender(k: String) = gs("fgGender_$k", "all")
    fun setFgGender(k: String, v: String) = ss("fgGender_$k", v)
    fun fgOpen(k: String) = gb("fgOpen_$k", true)
    fun setFgOpen(k: String, v: Boolean) = sb("fgOpen_$k", v)
    fun fgPrivate(k: String) = gb("fgPrivate_$k", true)
    fun setFgPrivate(k: String, v: Boolean) = sb("fgPrivate_$k", v)
    fun fgMin(k: String) = gi("fgMin_$k", 4)
    fun setFgMin(k: String, v: Int) = si("fgMin_$k", v)
    fun fgMax(k: String) = gi("fgMax_$k", 8)
    fun setFgMax(k: String, v: Int) = si("fgMax_$k", v)

    @Volatile var engComment = false
    @Volatile var cmDone = 0
    @Volatile var cmFail = 0

    fun smTextAt(i: Int): String = gs("smText$i", if (i == 1) gs("smText", "") else "")
    fun setSmTextAt(i: Int, v: String) = ss("smText$i", v)
    var smName: Boolean
        get() = gb("smName", false); set(v) = sb("smName", v)
    var smStory: Boolean
        get() = gb("smStory", false); set(v) = sb("smStory", v)
    var smPhoto: Boolean
        get() = gb("smPhoto", false); set(v) = sb("smPhoto", v)
    var smVideo: Boolean
        get() = gb("smVideo", false); set(v) = sb("smVideo", v)
    var smReel: Boolean
        get() = gb("smReel", false); set(v) = sb("smReel", v)
    var smOpen: Boolean
        get() = gb("smOpen", true); set(v) = sb("smOpen", v)
    var smPrivate: Boolean
        get() = gb("smPrivate", false); set(v) = sb("smPrivate", v)
    var smGender: String
        get() = gs("smGender", "all"); set(v) = ss("smGender", v)
    var smRot: Int
        get() = gi("smRot", 0); set(v) = si("smRot", v)
    var smCount: Int
        get() = gi("smCount", 30); set(v) = si("smCount", v)
    var smMin: Int
        get() = gi("smMin", 25); set(v) = si("smMin", v)
    var smMax: Int
        get() = gi("smMax", 60); set(v) = si("smMax", v)
    /** Boş olmayan mesaj şablonları (1–5), sıra ilə növbələşir. */
    fun smMessages(): List<String> = (1..5).map { smTextAt(it).trim() }.filter { it.isNotEmpty() }

    private val smSent = HashSet<String>()
    @Synchronized fun smWas(n: String) = smSent.contains(n)
    @Synchronized fun smAdd(n: String) {
        smSent.add(n)
        prefs?.edit()?.putStringSet("smSent", HashSet(smSent))?.apply()
    }
    @Synchronized fun smClear() { smSent.clear(); prefs?.edit()?.remove("smSent")?.apply() }
    @Synchronized fun smSentCount() = smSent.size
    @Synchronized fun smAll(): List<String> = smSent.toList()

    @Volatile var ufDone = 0
    @Volatile var ufFail = 0
    var ufCount: Int
        get() = gi("ufCount", 20); set(v) = si("ufCount", v)
    var ufMin: Int
        get() = gi("ufMin", 10); set(v) = si("ufMin", v)
    var ufMax: Int
        get() = gi("ufMax", 25); set(v) = si("ufMax", v)

    // ---------- LIKE tabı ----------
    var lkLink: String
        get() = gs("lkLink", ""); set(v) = ss("lkLink", v)
    /** "likers" | "comments" | "both" */
    var lkSrc: String
        get() = gs("lkSrc", "likers"); set(v) = ss("lkSrc", v)
    // Mesaj göndərmədən sonra tək istifadəçi üçün müvəqqəti seçimlər (LIKE tabının ayarlarına toxunmur)
    @Volatile var eng = false
    @Volatile var engStories = false
    @Volatile var engPhoto = false
    @Volatile var engVideo = false
    @Volatile var engReel = false
    @Volatile var engLikeStory = true
    @Volatile var engWatch = 0
    var lkStories: Boolean
        get() = if (eng) engStories else gb("lkStories", true); set(v) = sb("lkStories", v)
    var lkStoryLikes: Int
        get() = gi("lkStoryLikes", 2); set(v) = si("lkStoryLikes", v)
    var lkPosts: Boolean
        get() = if (eng) (engPhoto || engVideo || engReel) else gb("lkPosts", true); set(v) = sb("lkPosts", v)
    var lkPhoto: Boolean
        get() = if (eng) engPhoto else gb("lkPhoto", true); set(v) = sb("lkPhoto", v)
    var lkVideo: Boolean
        get() = if (eng) engVideo else gb("lkVideo", true); set(v) = sb("lkVideo", v)
    var lkReel: Boolean
        get() = if (eng) engReel else gb("lkReel", true); set(v) = sb("lkReel", v)
    var lkMax: Int
        get() = gi("lkMax", 20); set(v) = si("lkMax", v)
    var lkWatch: Int
        get() = gi("lkWatch", 4); set(v) = si("lkWatch", v)
    var lkMin: Int
        get() = gi("lkMin", 20); set(v) = si("lkMin", v)
    var lkMaxD: Int
        get() = gi("lkMaxD", 40); set(v) = si("lkMaxD", v)

    var tab: String
        get() = gs("tab", "follow")
        set(v) = ss("tab", v)

    fun phrases(): List<String> =
        if ((cmStoryShared || (eng && engStoryCmt)) && cmList().isNotEmpty()) cmList()
        else comments.split("\n").map { it.trim() }.filter { it.isNotEmpty() }

    /** Postlara şərh yazılsınmı (LIKE tabı seçimi, ya da Follow-dan sonrakı müvəqqəti seçim). */
    val commentPosts: Boolean get() = if (eng) engComment else lkCmPost
}
