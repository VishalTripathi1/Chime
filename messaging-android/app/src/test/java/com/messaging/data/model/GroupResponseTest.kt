package com.messaging.data.model

import com.google.gson.Gson
import com.messaging.data.model.response.GroupResponse
import org.junit.Assert.*
import org.junit.Test

class GroupResponseTest {
    @Test fun readsAdminStatusFromExistingAndNewServers() {
        for (key in listOf("admin", "isAdmin")) {
            val group = Gson().fromJson("""{"id":1,"groupName":"Team","$key":true,"members":[{"user":{"id":2},"$key":true}]}""", GroupResponse::class.java)
            assertTrue(group.isAdmin)
            assertTrue(group.members.single().isAdmin)
        }
    }
}
