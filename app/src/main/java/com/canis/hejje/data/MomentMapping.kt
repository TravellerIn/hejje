package com.canis.hejje.data

import com.canis.hejje.data.db.MomentEntity
import com.canis.hejje.domain.BackupMoment
import com.canis.hejje.domain.Moment

fun MomentEntity.toMoment() = Moment(id, uuid, kind, name, note, lat, lon, time, speed, rpm)
fun MomentEntity.packed() = BackupMoment(uuid, kind, name, note, lat, lon, time, speed, rpm, createdAt, editedAt)
fun BackupMoment.entity(id: Long = 0) = MomentEntity(id, uuid, kind, name, note, lat, lon, time, speed, rpm, createdAt, editedAt)
