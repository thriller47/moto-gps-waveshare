package com.motogps.android.viewmodel

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Read all matching rows in overlapping envelopes, without a nearest-centre SQL limit. */
internal object StopCorridorSearch {
    suspend fun find(context: Context, kind: SmartStopKind, route: SmartStopRoute,
                     lo: Double, hi: Double, radiusKm: Int): List<PlaceSearchResult> {
        val windows = route.stopWindows(lo,hi,radiusKm)
        val job = currentCoroutineContext()
        val out = ArrayList<PlaceSearchResult>()
        if (kind.tourist.isNotEmpty()) {
            val file = OfflineTouristPlaceSearch.file(context)
            require(file.isFile) { "Indice Tourist Road DNA non installato" }
            val marks = kind.tourist.joinToString(",") { "?" }
            val sql = """SELECT rowid,category,name,lat,lon,min_lat,max_lat,min_lon,max_lon,
                geometry_type,location_quality FROM tourist_poi
                WHERE category IN ($marks) AND max_lat>=? AND min_lat<=?
                AND max_lon>=? AND min_lon<=? AND name!=''"""
            val points = route.points.filterIndexed { i,_ -> route.chainage[i] in lo..hi }
            val seen = HashSet<Long>()
            SQLiteDatabase.openDatabase(file.absolutePath,null,SQLiteDatabase.OPEN_READONLY).use { db ->
                for (window in windows) {
                    job.ensureActive()
                    db.rawQuery(sql,kind.tourist.toTypedArray()+window.args()).use { c ->
                        while(c.moveToNext()) {
                            job.ensureActive()
                            if (!seen.add(c.getLong(0))) continue
                            val poi = RoadDnaPoi(c.getString(2),c.getString(1),c.getString(9)=="area",0,
                                c.getDouble(3),c.getDouble(4),c.getString(10)=="exact",
                                c.getDouble(5),c.getDouble(6),c.getDouble(7),c.getDouble(8))
                            TouristStopAccess.resolve(kind,poi,points)?.let(out::add)
                        }
                    }
                }
            }
        } else {
            val filter = when(kind) {
                SmartStopKind.FUEL -> "category='fuel'"
                SmartStopKind.COFFEE -> "category IN ('cafe','bar') AND subtype IN ('cafe','bar')"
                SmartStopKind.FOOD -> "category='restaurant'"
                SmartStopKind.HOTEL -> "category='hotel'"
                else -> error("Categoria sosta non supportata")
            }
            val sql = """SELECT category,subtype,name,brand,lat,lon FROM poi_places
                WHERE $filter AND lat BETWEEN ? AND ? AND lon BETWEEN ? AND ?"""
            require(OfflinePoiCategorySearch.available(context)) { "Indice servizi Photon non installato o non leggibile" }
            val seen = HashSet<Pair<Double,Double>>()
            OfflinePhotonPlaceSearch.withReadOnlyDb(context) { db ->
                for(window in windows) {
                    job.ensureActive()
                    db.rawQuery(sql,window.args()).use { c ->
                        while(c.moveToNext()) {
                            job.ensureActive()
                            val lat=c.getDouble(4)
                            val lon=c.getDouble(5)
                            if (!seen.add(lat to lon)) continue
                            val subtype=c.getString(1).orEmpty()
                            val label=OfflinePoiCategorySearch.italianSubtypeLabel(subtype,c.getString(0))
                            val name=c.getString(2).orEmpty().trim().ifBlank { c.getString(3).orEmpty().ifBlank { label } }
                            out.add(PlaceSearchResult(name,label,label,lat,lon,searchSource="Photon POI",photonKind=subtype))
                        }
                    }
                }
            }
        }
        return out
    }
}
