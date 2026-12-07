package com.messaging.data.datasource.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "hidden_messages")
data class HiddenMessageEntity(@PrimaryKey val messageId: Long)
