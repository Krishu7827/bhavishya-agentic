/* One place to change site-wide details. Edit and redeploy. Empty values are simply not shown. */
window.BHAVISHYA = {
  // Google Play listing. Empty until the app is published: buttons then say "Coming soon".
  playStoreUrl: "",
  // The backend (AWS). The app uses https://bhavishya.site/agentic; vercel.json forwards /agentic there once set up.
  apiBase: "https://bhavishya.site/agentic",
  supportEmail: "support@bhavishya.site",
  // Shown on Support, Privacy, Terms and Refunds. Payment gateways and Indian law expect a real business address and a
  // grievance officer (name + email). Fill these in before launch.
  legalName: "",
  address: "",
  grievanceOfficer: "",   // e.g. "Krishna Kumar, grievance@bhavishya.site"
};
