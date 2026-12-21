export function Sailboat() {
  return (
    <svg
      className="sailboat"
      viewBox="0 0 240 108"
      fill="none"
      aria-hidden="true"
    >
      <defs>
        <linearGradient id="sunset" x2="0" y2="1">
          <stop stopColor="#FFD374" />
          <stop offset="1" stopColor="#FFEEC2" />
        </linearGradient>
        <linearGradient id="sail" x1="0" x2=".9" y2="1">
          <stop stopColor="#67D5FF" />
          <stop offset="1" stopColor="#1776F6" />
        </linearGradient>
        <linearGradient id="ripple">
          <stop stopColor="#8EDDFC" stopOpacity="0" />
          <stop offset=".36" stopColor="#2DB2FA" />
          <stop offset=".6" stopColor="#1776F6" />
          <stop offset="1" stopColor="#8EDDFC" stopOpacity="0" />
        </linearGradient>
      </defs>
      <circle cx="146" cy="58" r="26" fill="url(#sunset)" />
      <path
        d="M52 61H28M44 51h33m106 11h20m-38-14h23"
        stroke="#99D9FC"
        strokeLinecap="round"
        strokeWidth="2"
      />
      <path
        d="M65 30q6-2 9 3 2-6 8-6m-34 14q4-1 7 2 2-4 6-4m102-22q4-1 7 2 2-4 6-4"
        stroke="#518BBF"
        strokeLinecap="round"
        strokeWidth="2"
      />
      <path d="M118 5Q87 40 83 70L118 65Z" fill="url(#sail)" />
      <path d="M122 16V65L145 70Q144 44 122 16" fill="#176AF6" />
      <path
        d="M120 5V76"
        stroke="#22579E"
        strokeWidth="2"
        strokeLinecap="round"
      />
      <path d="M75 73Q116 77 157 72L143 86H89Z" fill="#184D9B" />
      <path
        d="M0 82C46 72 71 92 115 81S194 85 240 75Q187 97 121 88T0 82"
        fill="url(#ripple)"
      />
      <path
        d="M34 92C75 83 88 102 139 91S192 96 210 90Q181 98 148 96T34 92"
        fill="url(#ripple)"
        opacity=".68"
      />
      <path
        d="M87 103Q101 98 122 101T163 101Q139 108 87 103"
        fill="url(#ripple)"
        opacity=".45"
      />
    </svg>
  )
}

export function Waves() {
  return (
    <svg
      className="waves"
      viewBox="0 0 1440 160"
      preserveAspectRatio="none"
      aria-hidden="true"
    >
      <path
        d="M0 10C286 32 330 181 812 118S1220 34 1440 8V160H0Z"
        fill="currentColor"
        opacity=".3"
      />
      <path
        d="M0 44C345 63 351 182 793 140S1299 40 1440 66V160H0Z"
        fill="currentColor"
        opacity=".4"
      />
      <path
        d="M0 108C184 47 421 74 739 140S1131 129 1440 93V160H0Z"
        fill="currentColor"
        opacity=".55"
      />
      <path
        d="M0 22C257 16 419 223 825 122S1347 48 1440 41"
        stroke="currentColor"
        fill="none"
      />
    </svg>
  )
}
