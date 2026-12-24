package az.audit.manager

/**
 * Hashtag mühərrikinin ayarları. Hər başladan yer öz ayarlarını saxlayır:
 * "tag" = Hashtag tabı, "story" = Story tabının hashtag mənbəyi, "like" = Like tabının hashtag mənbəyi.
 */
class TagCfg(
    val text: String, val count: Int,
    val like: Boolean, val comment: Boolean, val story: Boolean, val follow: Boolean,
    val flLikers: Boolean, val flComm: Boolean, val perPost: Int, val dMin: Int, val dMax: Int,
    val cmLike: Boolean, val cmLikes: Int,
    val pFollow: Boolean, val pStory: Boolean, val pStoryLike: Boolean, val pStoryCmt: Boolean,
    val pPost: Boolean, val pPostCmt: Boolean, val pMsg: Boolean, val pplMax: Int,
    val wMin: Int, val wMax: Int,
    val photo: Boolean, val video: Boolean, val reel: Boolean,
    val onlyStory: Boolean = false,
    val cmLikeCol: Boolean = false
) {
    companion object {
        val keys = listOf(
            "text", "count", "like", "comment", "story", "follow", "flLikers", "flComm", "perPost", "dMin", "dMax",
            "cmLike", "cmLikes", "pFollow", "pStory", "pStoryLike", "pStoryCmt", "pPost", "pPostCmt", "pMsg", "pplMax",
            "wMin", "wMax", "photo", "video", "reel", "onlyStory", "cmLikeCol"
        )

        fun load(o: String): TagCfg {
            if (o == "tag") return TagCfg(
                StoryStore.tgText, StoryStore.tgCount, StoryStore.tgLike, StoryStore.tgComment, StoryStore.tgStory, StoryStore.tgFollow,
                StoryStore.tgFlLikers, StoryStore.tgFlComm, StoryStore.tgPerPost, StoryStore.tgMin, StoryStore.tgMax,
                StoryStore.tgCmLike, StoryStore.tgCmLikes,
                StoryStore.tgPFollow, StoryStore.tgPStory, true, StoryStore.tgPStoryCmt,
                StoryStore.tgPPost, StoryStore.tgPPostCmt, StoryStore.tgPMsg, StoryStore.tgPplMax,
                3, 7, true, true, true, StoryStore.tgOnlyStory, StoryStore.tgCmLikeCol
            )
            fun b(k: String, d: Boolean) = StoryStore.tcB(o, k, d)
            fun i(k: String, d: Int) = StoryStore.tcI(o, k, d)
            return TagCfg(
                StoryStore.tcS(o, "text", ""), i("count", 20), b("like", true), b("comment", false), b("story", false), b("follow", false),
                b("flLikers", true), b("flComm", true), i("perPost", 10), i("dMin", 20), i("dMax", 45),
                b("cmLike", false), i("cmLikes", 5),
                b("pFollow", false), b("pStory", true), b("pStoryLike", true), b("pStoryCmt", false),
                b("pPost", o == "story" || o == "like"), b("pPostCmt", false), false, i("pplMax", 30),
                i("wMin", 3), i("wMax", 7), b("photo", true), b("video", true), b("reel", true), b("onlyStory", false), b("cmLikeCol", false)
            )
        }
    }
}
