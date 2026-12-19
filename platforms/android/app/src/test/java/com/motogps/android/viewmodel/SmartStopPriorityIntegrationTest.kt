package com.motogps.android.viewmodel
import org.junit.Test

class SmartStopPriorityIntegrationTest {
    @Test fun contract() {
    val near=listOf(40.0,80.0,120.0,10.0,150.0,3.0,4.0,5.0)
    val far=listOf(200.0,500.0,300.0)
    check(SmartStopPriority.shortlist(far+near,8){it}==near.take(6)+far.take(2))
    check(SmartStopPriority.shortlist(near,8){it}==near)
    check(SmartStopPriority.shortlist(far,8){it}==far)
    check(SmartStopPriority.shortlist(near+far.take(1),8){it}==near.take(7)+far.take(1))
    check(SmartStopPriority.tier(150.0)==0 && SmartStopPriority.tier(150.001)==1)
}

}
