package com.motogps.android.ai

/** Standalone JVM smoke: no Android runtime or model assets. */
fun main() {
    val labels = listOf("O", "B-X", "I-X", "B-Y", "I-Y")
    fun row(vararg x: Int) = x.map { it.toDouble() }.toDoubleArray()
    check(V9Bio.decode(arrayOf(row(4,3,0,0,0),row(0,0,10,0,0)),listOf(0 to 1,2 to 3),labels)==listOf("B-X","I-X"))
    check(V9Bio.decode(arrayOf(row(0,9,0,0,0),row(0,0,99,0,0),row(5,1,99,0,0)),listOf(0 to 1,0 to 0,2 to 3),labels)==listOf("B-X","O","O"))
    val random=java.util.Random(47)
    repeat(100) {
        val rows=Array(4) { DoubleArray(5) { (random.nextInt(11)-5).toDouble() } }
        val path=V9Bio.decode(rows,List(4) { it to it+1 },labels)
        fun valid(p: List<String>) = p.indices.all { j -> !p[j].startsWith("I-") || j>0 && p[j-1] in listOf("B-"+p[j].substring(2),p[j]) }
        fun score(p: List<String>) = p.indices.sumOf { rows[it][labels.indexOf(p[it])] }
        var max=Double.NEGATIVE_INFINITY
        for(a in labels) for(b in labels) for(c in labels) for(d in labels) {
            val p=listOf(a,b,c,d); if(valid(p)) max=maxOf(max,score(p))
        }
        check(valid(path) && score(path)==max)
    }
    val state=V9RouteState(true,listOf("Alba","Bra","Cuneo"),2,"Torino")
    fun input(text: String,intent: String,vararg pairs: Pair<String,String>,prefs: Set<String> = emptySet()): V9Input {
        val slots=pairs.map { (role,s) -> val a=text.indexOf(s); V9Slot(role,a,a+s.length,s) }.sortedBy { it.start }
        return V9Input(text,intent,slots,prefs)
    }
    fun gate(p: V9Input, s: V9RouteState=state)=V9Guard.check(p,s)
    fun blocked(p: V9Input,s: V9RouteState=state)=check(gate(p,s).disposition==V9Disposition.CLARIFY)
    check(gate(input("non cambiare niente","NO_ACTION",prefs=setOf("POI_FUEL"))).preferences.isEmpty())
    blocked(input("forse ripartiamo","REJECT"))
    val stop=input("caffe tra quindici minuti","STOP_COFFEE","STOP_TIME" to "quindici minuti",prefs=setOf("POI_FUEL","CURVY_HIGH"))
    check(gate(stop).let { it.disposition==V9Disposition.PREVIEW && it.quantities["STOP_TIME"]==15 && it.preferences.isEmpty() })
    blocked(stop,V9RouteState(false))
    blocked(input("benzina tra -5 minuti","STOP_FUEL","STOP_TIME" to "5 minuti"))
    blocked(input("benzina tra 3,5 km","STOP_FUEL","STOP_DISTANCE" to "5 km"))
    blocked(input("benzina tra 601 minuti","STOP_FUEL","STOP_TIME" to "601 minuti"))
    blocked(input("sosta dopo 26 km","STOP_FUEL","DURATION" to "26 km"))
    check(gate(input("sosta fra un'ora e mezza","STOP_FOOD","STOP_TIME" to "un'ora e mezza")).quantities["STOP_TIME"]==90)
    blocked(input("sosta tra 20 km massimo 51 km extra","STOP_FOOD","STOP_DISTANCE" to "20 km","MAX_EXTRA_DISTANCE" to "51 km"))
    blocked(input("rimuovi una tappa","REMOVE_STOP"))
    check(gate(input("togli la quarta tappa","REMOVE_STOP","STOP_NUMBER" to "quarta")).pendingIndex==1)
    blocked(input("togli la seconda tappa","REMOVE_STOP","STOP_NUMBER" to "seconda"))
    blocked(input("rimuovi Alba","REMOVE_STOP","STOP_NAME" to "Alba"),state.copy(pending=listOf("Alba","Alba")))
    blocked(input("anticipa la terza","MOVE_UP","STOP_NUMBER" to "terza"))
    blocked(input("posticipa la quinta","MOVE_DOWN","STOP_NUMBER" to "quinta"))
    check(gate(input("aggiungi Savigliano","ADD_PLACE","WAYPOINT" to "Savigliano")).disposition==V9Disposition.PREVIEW)
    blocked(input("da Milano a Genova","REPLACE_DESTINATION","PREVIOUS_PLACE" to "Milano","DESTINATION" to "Genova"))
    blocked(input("passiamo da Alba","NEW_ROUTE","WAYPOINT" to "Alba"))
    blocked(input("vai a Bra","NEW_ROUTE","DESTINATION" to "Bra",prefs=setOf("CURVY_LOW","CURVY_HIGH")))
    check(gate(input("vai a Bra","NEW_ROUTE","DESTINATION" to "Bra")).reason=="confirm_route_change")
    blocked(input("vai a Bra","NEW_ROUTE","DESTINATION" to "Bra").copy(slots=listOf(V9Slot("DESTINATION",0,3,"Bra"))))
    println("V9e2 JVM checks passed: 102 BIO paths and 22 guard scenarios; preview only")
}
