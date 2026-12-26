package me.vripper.services

import me.vripper.model.Image
import me.vripper.model.Post
import me.vripper.model.PostState

interface IPostQueryEndpoint {
    suspend fun findPost(postEntityId: Long): Post
    suspend fun getPostState(): PostState
    suspend fun findImagesByPostEntityId(postEntityId: Long): List<Image>
    suspend fun findPreviewsByPostEntityId(postEntityId: Long): List<String>
}
