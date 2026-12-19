package com.appforge.di

import android.content.Context
import androidx.room.Room
import com.appforge.data.ProjectRepositoryImpl
import com.appforge.data.SettingsRepositoryImpl
import com.appforge.data.local.AppForgeDao
import com.appforge.data.local.AppForgeDatabase
import com.appforge.domain.ProjectRepository
import com.appforge.domain.SettingsRepository
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {
    @Provides
    @Singleton
    fun database(@ApplicationContext context: Context): AppForgeDatabase =
        Room.databaseBuilder(context, AppForgeDatabase::class.java, "appforge.db")
            .build()

    @Provides
    fun dao(db: AppForgeDatabase): AppForgeDao = db.dao()
}

@Module
@InstallIn(SingletonComponent::class)
abstract class RepositoryModule {
    @Binds abstract fun projects(impl: ProjectRepositoryImpl): ProjectRepository
    @Binds abstract fun settings(impl: SettingsRepositoryImpl): SettingsRepository
}
