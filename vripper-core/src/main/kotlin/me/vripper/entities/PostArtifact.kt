package me.vripper.entities

enum class ArtifactType {
    FOLDER,
    ZIP,
}

enum class PostActionType {
    POST_PROCESSING,
    TRIGGER,
}

enum class PostProcessingAction {
    NONE,
    COMPRESS,
}

enum class ProcessingState {
    NONE,
    PENDING,
    COMPRESSING,
    READY,
    DONE,
    FAILED,
}
