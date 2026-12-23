package org.koitharu.kotatsu.core.parser.favicon

import androidx.annotation.DrawableRes
import org.koitharu.kotatsu.R

/** Local source marks are keyed by parser identity, never by a translated title. */
@DrawableRes
internal fun bundledSiteIcon(source: String): Int? = when (source) {
    "brand_madara_scans" -> R.drawable.site_madarascans_com
    "brand_mangadna" -> R.drawable.site_mangadna_com
    "brand_mangafire" -> R.drawable.site_mangafire_to
    "brand_mangafreak" -> R.drawable.site_mangafreak_net
    "brand_manganato" -> R.drawable.site_manganato_gg
    "brand_manhuaplus_top" -> R.drawable.site_manhuaplus_top
    "brand_toomics" -> R.drawable.site_toomics_com
    "em_mangadot_net_en" -> R.drawable.site_mangadot_net
    "em_toonkotsu_com_en" -> R.drawable.site_toonkotsu_com
    "emoe_mangadoom_en" -> R.drawable.site_manga_doom_com
    "ko_mangakakalot_gg_en" -> R.drawable.site_mangakakalot_gg
    "kt_comicsvalley_com_en" -> R.drawable.site_comicsvalley_com
    "ky_bakaloli_eu_en" -> R.drawable.site_bakaloli_eu
    "ky_comic_asura_en" -> R.drawable.site_comicasura_net
    "ky_fanfox_net_en" -> R.drawable.site_fanfox_net
    "ky_genztoons_net_en" -> R.drawable.site_genztoons_net
    "ky_global_toptoon_com_en" -> R.drawable.site_global_toptoon_com
    "ky_gocomics_com_en" -> R.drawable.site_gocomics_com
    "ky_infinityscans_org_en" -> R.drawable.site_infinityscans_org
    "ky_pixiv_net_en" -> R.drawable.site_pixiv_net
    "ky_revivalscans_com_en" -> R.drawable.site_revivalscans_com
    "ky_violetmanga_com_en" -> R.drawable.site_violetmanga_com
    "mh_1manga_co_en" -> R.drawable.site_1manga_co
    "mh_arenascan_com_en" -> R.drawable.site_arenascan_com
    "mh_arknightscomics_global_en" -> R.drawable.site_arknights_global
    "mh_asmotoon_com_en" -> R.drawable.site_asmotoon_com
    "mh_asurascans_com_en" -> R.drawable.site_asurascans_com
    "mh_chikari_moe_en" -> R.drawable.site_chikari_moe
    "mh_divascans_org_en" -> R.drawable.site_divascans_org
    "mh_doujins_en" -> R.drawable.site_doujins_com
    "mh_drakecomic_net_en" -> R.drawable.site_drakecomic_net
    "mh_dresdencodak_com_en" -> R.drawable.site_dresdencodak_com
    "mh_elftoon_net_en" -> R.drawable.site_elftoon_net
    "mh_en_thunderscans_com_en" -> R.drawable.site_en_thunderscans_com
    "mh_ezmanga_org_en" -> R.drawable.site_ezmanga_org
    "mh_flamecomics_xyz_en" -> R.drawable.site_flamecomics_xyz
    "mh_hivetoons_org_en" -> R.drawable.site_hivetoons_org
    "mh_kaliscans_org_en" -> R.drawable.site_kaliscans_org
    "mh_lunatoons_net_en" -> R.drawable.site_lunatoons_net
    "mh_madaradex_en" -> R.drawable.site_madaradex_org
    "mh_mangade_io_en" -> R.drawable.site_mangade_io
    "mh_mangadex_org_all" -> R.drawable.site_mangadex_org
    "mh_mangadex_org_en" -> R.drawable.site_mangadex_org
    "mh_mangagg_com_en" -> R.drawable.site_mangagg_com
    "mh_mangago_me_en" -> R.drawable.site_mangago_me
    "mh_mangagoku_com_en" -> R.drawable.site_mangagoku_com
    "mh_mangakakalot_fun_en" -> R.drawable.site_mangakakalot_fun
    "mh_manhuaplus_com_en" -> R.drawable.site_manhuaplus_com
    "mh_manhuatop_org_en" -> R.drawable.site_manhuatop_org
    "mh_manhwa18_com_en" -> R.drawable.site_manhwa18_com
    "mh_manhwacomics_com_en" -> R.drawable.site_manhwacomics_com
    "mh_manhwatoon_me_en" -> R.drawable.site_manhwatoon_me
    "mh_omegascans_org_en" -> R.drawable.site_omegascans_org
    "mh_orion_scans_com_en" -> R.drawable.site_orion_scans_com
    "mh_phoenixscans_com_it" -> R.drawable.site_phoenixscans_com
    "mh_qimanga_com_en" -> R.drawable.site_qimanga_com
    "mh_roliascan_com_en" -> R.drawable.site_roliascan_com
    "mh_stonescape_xyz_en" -> R.drawable.site_stonescape_xyz
    "mh_toongod_org_en" -> R.drawable.site_toongod_org
    "mh_toongrab_com_en" -> R.drawable.site_toongrab_com
    "mh_toonily_com_en" -> R.drawable.site_toonily_com
    "mh_toonizy_com_en" -> R.drawable.site_toonizy_com
    "mh_toontaku_com_tr" -> R.drawable.site_toontaku_com
    "ny_culturedworks_com_en" -> R.drawable.site_culturedworks_com
    "ny_genzupdates_com_en" -> R.drawable.site_genztoons_net
    "ny_manytoon_pro_en" -> R.drawable.site_manytoon_pro
    "ny_nhentai_net_all" -> R.drawable.site_nhentai_net
    "ny_philiascans_org_en" -> R.drawable.site_philiascans_org
    "ny_ravenscans_org_en" -> R.drawable.site_ravenscans_org
    "ny_rizzfables_com_en" -> R.drawable.site_rizzfables_com
    "ny_toontop_io_en" -> R.drawable.site_toontop_io
    else -> if (source.startsWith("mh_mangadex_org_")) R.drawable.site_mangadex_org else null
}
