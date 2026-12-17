package cc.fascinated.prism.minecraft.vote;

public record VoteTally(boolean sourceInstalled, long received, long recorded, long skippedUnknownPlayer, long skippedInvalidSite) {

	public static final VoteTally NOT_INSTALLED = new VoteTally(false, 0, 0, 0, 0);
}
