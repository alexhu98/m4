package com.prettygoodcomputing.m4.core.store

/**
 * K4's storage volume names (DataStore.getVolumeName and setVolumeName, Formatter.formatFolderName's lookup): a
 * removable volume's name is saved in `storage-volume` under its uuid the first time the system knows it, so the
 * folder still shows it once the drive is unplugged.
 */
class VolumeNames(stores: KeyValueStores, private val systemName: (uuid: String) -> String?) {
    private val volumes = stores.open(STORAGE_VOLUME)

    @Synchronized
    fun saved(folder: String): String = volumes.getString(FolderUrls.parseUuid(folder)).orEmpty()

    @Synchronized
    fun save(folder: String, name: String) {
        volumes.edit { putString(FolderUrls.parseUuid(folder), name) }
    }

    // LibraryText.formatFolderName's volumeName: the saved name, else the system's, saved; "" when neither has one
    @Synchronized
    fun name(url: String, uuid: String): String {
        saved(url).takeIf { it.isNotEmpty() }?.let { return it }
        val name = systemName(uuid) ?: return ""
        save(url, name)
        return name
    }

    companion object {
        const val STORAGE_VOLUME = "storage-volume"
    }
}
