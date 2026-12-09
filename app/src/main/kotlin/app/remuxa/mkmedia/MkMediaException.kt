package app.remuxa.mkmedia

class MkMediaException(
    val errorCode: Int,
    message: String,
) : Exception(message) {
    val isInvalidData: Boolean get() = errorCode == AVERROR_INVALIDDATA

    private companion object {
        // FFmpeg: -MKTAG('I', 'N', 'D', 'A')
        const val AVERROR_INVALIDDATA = -0x41444E49
    }
}
