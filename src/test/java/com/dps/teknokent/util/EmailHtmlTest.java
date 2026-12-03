package com.dps.teknokent.util;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

class EmailHtmlTest {

	@Test
	void keepsFormattingAndDropsEverythingThatCanRunOrLoad() {
		String clean = EmailHtml.sanitize("<p onclick=\"x()\">Merhaba <strong>Ayşe</strong></p><script>x()</script>"
				+ "<img src=\"https://track.test/p.gif\"><iframe src=\"https://x.test\"></iframe>"
				+ "<a href=\"javascript:x()\">a</a><a href=\"https://menton.com.tr\">b</a><style>p{}</style>");

		assertThat(clean).contains("<strong>Ay").contains("href=\"https://menton.com.tr\"")
				.doesNotContain("onclick", "script", "img", "iframe", "javascript", "style");
	}

	@Test
	void theTextTwinKeepsLinesListsAndLinkAddresses() {
		String clean = EmailHtml.sanitize("<p>Merhaba &amp; hoş geldin</p><ul><li>Bir</li><li>İki</li></ul>"
				+ "<p><a href=\"https://menton.com.tr/invite\">Kayıt ol</a></p>");

		assertThat(EmailHtml.toText(clean)).isEqualTo(
				"Merhaba & hoş geldin\n- Bir\n- İki\n\nKayıt ol (https://menton.com.tr/invite)");
	}

	@Test
	void aLinkThatShowsItsOwnAddressIsWrittenOnce() {
		assertThat(EmailHtml.toText(EmailHtml.sanitize("<a href=\"https://x.test\">https://x.test</a>")))
				.isEqualTo("https://x.test");
	}

	@Test
	void anEditorsLinkStaysClickableAndOnlyAnHttpsOneDoes() {
		String link = "<p><a target=\"_blank\" rel=\"noopener noreferrer nofollow\" href=\"%s\">Kayıt</a></p>";

		String https = EmailHtml.sanitize(link.formatted("https://menton.com.tr/invite"));
		assertThat(https).contains("<a href=\"https://menton.com.tr/invite\"").contains("</a>");
		assertThat(EmailHtml.toText(https)).isEqualTo("Kayıt (https://menton.com.tr/invite)");
		assertThat(EmailHtml.sanitize(link.formatted("http://eski.example/a"))).doesNotContain("href");
		assertThat(EmailHtml.toText(EmailHtml.sanitize(link.formatted("http://eski.example/a")))).isEqualTo("Kayıt");
	}

	@Test
	void escapesANameForHtml() {
		assertThat(EmailHtml.escape("A & <b>")).isEqualTo("A &amp; &lt;b&gt;");
	}

	@Test
	void aTextMailBecomesParagraphsWithItsLinkLineAsAButton() {
		String html = EmailHtml.textWithButton(
				"Merhaba <Ali> & ekip,\n\nSaatlerinizi açmak için:\nhttps://menton.com.tr/mentor-profile?availability=edit"
						+ "\n\nmenton",
				"https://menton.com.tr/mentor-profile?availability=edit", "Müsait saatlerimi aç");

		assertThat(html).startsWith("<p ").contains("Merhaba &lt;Ali&gt; &amp; ekip,</p>")
				.contains(
						"Saatlerinizi açmak için:<br><a href=\"https://menton.com.tr/mentor-profile?availability=edit\"")
				.contains(">Müsait saatlerimi aç</a></p>").endsWith(">menton</p>");
		assertThat(html.split("<p ")).hasSize(4);
	}

	@Test
	void aLineThatOnlyMentionsTheLinkStaysText() {
		String html = EmailHtml.textWithButton("Açmak için: https://x.test\n\"<b>\"", "https://x.test", "Aç");

		assertThat(html).doesNotContain("<a ").contains("Açmak için: https://x.test<br>&quot;&lt;b&gt;&quot;");
	}
}
