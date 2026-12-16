/*
 * kPhotos, a fork of Photos for Proton (Copyright (C) 2026 Akoos <https://akoos.eu>,
 * https://github.com/gitakoos/proton-photos).
 *
 * This file is part of kPhotos.
 *
 * kPhotos is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License version 3 as
 * published by the Free Software Foundation.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE. See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program. If not, see <https://www.gnu.org/licenses/>.
 */


package ch.eigerone.kphotos.di

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import ch.eigerone.kphotos.data.cloud.kdrive.AesGcmCipher
import ch.eigerone.kphotos.data.cloud.kdrive.AndroidKeystoreKey
import ch.eigerone.kphotos.data.cloud.kdrive.ContentResolverUploadSource
import ch.eigerone.kphotos.data.cloud.kdrive.KDriveApi
import ch.eigerone.kphotos.data.cloud.kdrive.KDriveBackend
import ch.eigerone.kphotos.data.cloud.kdrive.KDriveSettings
import ch.eigerone.kphotos.data.cloud.kdrive.KDriveSetup
import ch.eigerone.kphotos.data.cloud.kdrive.SharedPreferencesStore
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import javax.inject.Qualifier
import javax.inject.Singleton

@Qualifier
@Retention(AnnotationRetention.BINARY)
annotation class KDriveHttp

/**
 * The kDrive pieces. They are provided as their own types and not yet bound as the app's [ch.eigerone.kphotos.data.cloud.CloudBackend]:
 * that switch comes with the kDrive repository.
 */
@Module
@InstallIn(SingletonComponent::class)
object KDriveModule {
    private const val PREFS = "kdrive_account"
    private const val KEY_ALIAS = "kphotos_kdrive_token_key"

    @Provides
    @Singleton
    @KDriveHttp
    fun provideKDriveHttp(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(120, TimeUnit.SECONDS)
        // No interceptors: nothing but the kDrive layer adds a header or logs a request.
        .build()

    @Provides
    @Singleton
    fun provideKDriveSettings(@ApplicationContext context: Context): KDriveSettings = KDriveSettings(
        SharedPreferencesStore(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)),
        AesGcmCipher({ AndroidKeystoreKey.getOrCreate(KEY_ALIAS) }),
    )

    @Provides
    @Singleton
    fun provideKDriveApi(@KDriveHttp client: OkHttpClient, settings: KDriveSettings): KDriveApi = KDriveApi(client, settings)

    @Provides
    @Singleton
    fun provideKDriveBackend(api: KDriveApi, source: ContentResolverUploadSource): KDriveBackend = KDriveBackend(api, source)

    @Provides
    @Singleton
    fun provideKDriveSetup(@KDriveHttp client: OkHttpClient): KDriveSetup = KDriveSetup(client)
}
