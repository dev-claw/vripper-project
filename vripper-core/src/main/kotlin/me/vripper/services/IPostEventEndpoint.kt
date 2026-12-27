package me.vripper.services

import kotlinx.coroutines.flow.Flow
import me.vripper.entities.PostActionEntity
import me.vripper.model.Image
import me.vripper.model.Metadata
import me.vripper.model.PostChange

interface IPostEventEndpoint {
    fun onPostChanges(): Flow<PostChange>
    fun onUpdateMetadata(): Flow<Metadata>
    fun onUpdateImagesByPostEntityId(postEntityId: Long): Flow<Image>
    fun onUpdateImages(): Flow<Image>
    fun onStopped(): Flow<Long>
    fun onUpdatePostActions(): Flow<PostActionEntity>
}
