package whl.trending.ai.core

object Constants {
    const val OFFICIAL_WEBSITE_URL = "https://trendingai.cn/app"
    const val FEEDBACK_URL = "https://github.com/HarlonWang/TrendingAI/issues"
    const val RELEASES_URL = "https://github.com/HarlonWang/TrendingAI/releases/latest"
    const val CHANGELOG_URL = "https://github.com/HarlonWang/TrendingAI/releases"
    const val PRIVACY_POLICY_URL = "https://trendingai.cn/privacy/"
    const val GITHUB_SPONSORS_URL = "https://github.com/sponsors/HarlonWang"

    /** 注销说明页：删除范围与邮件注销的办法 */
    fun deleteAccountUrl(language: String): String =
        if (language == "zh") "https://trendingai.cn/zh/delete-account/" else "https://trendingai.cn/delete-account/"
}
