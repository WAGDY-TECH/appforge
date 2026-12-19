package com.appforge.data.remote

import com.appforge.spec.AppSpec
import kotlinx.serialization.Serializable
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Path

/**
 * Backend proxy contract (docs/02-architecture.md §5).
 * The app holds NO API key: the proxy owns the AI key and build dispatch.
 * Base URL is user-configurable in Settings; empty means "no server yet".
 */
@Serializable
data class GenerateSpecRequest(val description: String, val locale: String = "ar")

@Serializable
data class RefineSpecRequest(val spec: AppSpec, val instruction: String)

@Serializable
data class SpecResponse(val spec: AppSpec)

@Serializable
data class CreateBuildRequest(val spec: AppSpec)

@Serializable
data class BuildResponse(
    val id: String,
    val status: String, // queued|building|succeeded|failed
    val message: String? = null,
    val downloadUrl: String? = null,
    val sha256: String? = null,
    val qrContent: String? = null,
)

interface AppForgeApi {
    @POST("v1/spec/generate")
    suspend fun generateSpec(@Body body: GenerateSpecRequest): SpecResponse

    @POST("v1/spec/refine")
    suspend fun refineSpec(@Body body: RefineSpecRequest): SpecResponse

    @POST("v1/builds")
    suspend fun createBuild(@Body body: CreateBuildRequest): BuildResponse

    @GET("v1/builds/{id}")
    suspend fun getBuild(@Path("id") id: String): BuildResponse
}
