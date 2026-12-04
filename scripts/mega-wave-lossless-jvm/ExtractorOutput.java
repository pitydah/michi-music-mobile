package androidx.media3.extractor;
public interface ExtractorOutput { TrackOutput track(int id,int type); void endTracks(); void seekMap(SeekMap map); }
