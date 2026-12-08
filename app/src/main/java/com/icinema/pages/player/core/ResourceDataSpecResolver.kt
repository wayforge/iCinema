package com.icinema.pages.player.core

import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.ResolvingDataSource
import com.icinema.data.network.ResourceUrlResolver
import javax.inject.Inject

@UnstableApi
class ResourceDataSpecResolver @Inject constructor(
    private val resourceUrlResolver: ResourceUrlResolver
) : ResolvingDataSource.Resolver {
    override fun resolveDataSpec(dataSpec: DataSpec): DataSpec {
        val original = dataSpec.uri.toString()
        val resolved = resourceUrlResolver.resolve(original)
        return if (resolved == original) dataSpec else dataSpec.withUri(Uri.parse(resolved))
    }
}
