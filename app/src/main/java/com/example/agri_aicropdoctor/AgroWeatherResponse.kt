package com.example.agri_aicropdoctor

data class AgroWeatherResponse(
    val main: Main,
    val weather: List<Weather>
)

        data class Main(
            val temp: Double,
            val humidity: Int
        )

        data class Weather(
            val description: String
        )